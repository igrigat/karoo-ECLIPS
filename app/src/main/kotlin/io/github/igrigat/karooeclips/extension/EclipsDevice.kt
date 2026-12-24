package io.github.igrigat.karooeclips.extension

import android.os.SystemClock
import android.util.Log
import io.github.igrigat.karooeclips.Settings
import io.github.igrigat.karooeclips.ble.BleCommand
import io.github.igrigat.karooeclips.ble.EclipsBle
import io.github.igrigat.karooeclips.ble.GattEvent
import io.github.igrigat.karooeclips.core.EclipsStatus
import io.github.igrigat.karooeclips.core.LampDisplay
import io.github.igrigat.karooeclips.core.LightDetector
import io.github.igrigat.karooeclips.core.LightState
import io.github.igrigat.karooeclips.core.StatusParser
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.BatteryStatus
import io.hammerhead.karooext.models.ConnectionStatus
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.Device
import io.hammerhead.karooext.models.DeviceEvent
import io.hammerhead.karooext.models.OnBatteryStatus
import io.hammerhead.karooext.models.OnConnectionStatus
import io.hammerhead.karooext.models.OnDataPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Ergebnis eines Schaltbefehls. */
enum class SwitchResult { ON, OFF, NOT_CONNECTED, NO_RESPONSE }

/**
 * Die Lampe als Karoo-Sensor. Hält die BLE-Verbindung (mit Reconnect/Backoff) und
 * versorgt die ECLIPS-Kachel (über [LampState]) sowie den Akkustand des Sensors.
 */
class EclipsDevice(
    private val ble: EclipsBle,
    private val settings: Settings,
    extension: String,
    private val address: String,
    name: String?,
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val combinedTypeId = DataType.dataTypeId(extension, CombinedDataType.TYPE_ID)

    /** Was die Kachel zeigt (Akku-%, Restlaufzeit, Aktualisierungsregeln); Zugriff nur synchronisiert. */
    private val display = LampDisplay()

    /** Licht an/aus aus Strom und eigenen Schaltbefehlen; Zugriff nur synchronisiert. */
    private val light = LightDetector()

    /** Schaltbefehle an die Lampe; EclipsBle schreibt sie, solange eine Verbindung besteht. */
    private val commands = Channel<BleCommand>(Channel.UNLIMITED)

    /** true, solange Notifications aktiv sind und Befehle die Lampe erreichen können. */
    @Volatile private var subscribed = false

    /** Laufende Verbindungsschleife; [connectionLock] sorgt dafür, dass es nie zwei gleichzeitig gibt. */
    private var connection: Job? = null
    private val connectionLock = Mutex()

    /** Letzte iBat-Werte (mA) für den Lade-/Entlade-Pfeil, geglättet über ~15 s. */
    private val recentCurrents = ArrayDeque<Int>()

    /** Diagnose: zuletzt geloggte Statusfelder, damit nur Änderungen ins Log gehen. */
    @Volatile private var lastDiagFields: String? = null

    val source = Device(
        extension,
        "$PREFIX-$address",
        listOf(combinedTypeId),
        name ?: EclipsBle.DEVICE_NAME,
    )

    @Synchronized
    fun connect(emitter: Emitter<DeviceEvent>) {
        connection?.cancel()
        val job = scope.launch {
            // Wartet, bis eine vorherige Verbindung vollständig abgebaut ist.
            connectionLock.withLock {
                try {
                    connectionLoop(emitter)
                } finally {
                    // Sensor getrennt: Die Kachel darf nicht auf dem letzten Wert stehen bleiben.
                    clearReadings()
                }
            }
        }
        connection = job
        emitter.setCancellable { job.cancel() }
    }

    /** Endgültig trennen, wenn der Dienst endet; danach ist das Gerät nicht mehr benutzbar. */
    fun close() = scope.cancel()

    private suspend fun connectionLoop(emitter: Emitter<DeviceEvent>) {
        val parser = StatusParser()
        var backoffMs = MIN_BACKOFF_MS
        while (true) {
            emitter.onNext(OnConnectionStatus(ConnectionStatus.SEARCHING))
            parser.reset()
            synchronized(display) { display.reset() }
            synchronized(light) { light.reset() }
            // Befehle aus der Zeit ohne Verbindung verwerfen, sonst schaltet die Lampe später überraschend.
            while (commands.tryReceive().isSuccess) Unit
            try {
                runSession(emitter, parser) { backoffMs = MIN_BACKOFF_MS }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Verbindung zu $address beendet: ${e.message}")
            }
            emitNoData(emitter)
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    /** Läuft, bis die Verbindung abbricht oder der Watchdog sie wegen fehlender Daten beendet. */
    private suspend fun runSession(
        emitter: Emitter<DeviceEvent>,
        parser: StatusParser,
        onSubscribed: () -> Unit,
    ) = coroutineScope {
        val lastData = AtomicLong(SystemClock.elapsedRealtime())
        val stale = AtomicBoolean(false)
        var rawLogCount = 0

        val session = launch {
            ble.session(address, commands).collect { event ->
                when (event) {
                    is GattEvent.Subscribed -> {
                        Log.i(TAG, "Abo aktiv, MTU ${event.mtu}")
                        subscribed = true
                        lastData.set(SystemClock.elapsedRealtime())
                        onSubscribed()
                    }
                    is GattEvent.Data -> {
                        val text = String(event.bytes, Charsets.US_ASCII)
                        if (text.startsWith("Event")) {
                            // Ereignisse der Lampe (z. B. Moduswechsel) immer loggen – Bedeutung noch unklar.
                            Log.i(TAG, "Lampen-Ereignis: ${text.trim()}")
                        } else if (rawLogCount++ < RAW_LOG_LIMIT) {
                            val preview = text.replace("\r", "\\r").replace("\n", "\\n").take(80)
                            Log.d(TAG, "Rohdaten ${event.bytes.size} B: $preview")
                        }
                        parser.feed(event.bytes).forEach { status ->
                            lastData.set(SystemClock.elapsedRealtime())
                            stale.set(false)
                            emitStatus(emitter, status)
                        }
                    }
                }
            }
        }
        val watchdog = launch {
            while (isActive) {
                delay(WATCHDOG_TICK_MS)
                val age = SystemClock.elapsedRealtime() - lastData.get()
                if (age > RECONNECT_AFTER_MS) {
                    Log.w(TAG, "Seit ${age / 1000} s keine Daten – neu verbinden")
                    session.cancel()
                    break
                } else if (age > STALE_AFTER_MS && stale.compareAndSet(false, true)) {
                    emitter.onNext(OnConnectionStatus(ConnectionStatus.SEARCHING))
                    emitNoData(emitter)
                }
            }
        }
        try {
            session.join()
        } finally {
            subscribed = false
            watchdog.cancel()
        }
    }

    val isConnected: Boolean get() = subscribed

    val lightState: LightState get() = synchronized(light) { light.state }

    /**
     * Schaltet Front- und Rücklicht gemeinsam (wie „Licht an/aus“ in der Canyon-App).
     * [on] = null schaltet um; bei unbekanntem Zustand wird eingeschaltet (lieber Licht an als
     * nachts unerwartet aus). Kehrt erst zurück, wenn die Lampe den Befehl bestätigt hat oder nach
     * [EclipsBle.COMMAND_TIMEOUT_MS] nicht; der Zustand ändert sich nur bei Erfolg.
     */
    suspend fun switchLight(on: Boolean?): SwitchResult {
        if (!subscribed) {
            Log.w(TAG, "Licht schalten: keine Verbindung zu $address")
            return SwitchResult.NOT_CONNECTED
        }
        val target = on ?: (lightState != LightState.ON)
        Log.i(TAG, "Licht schalten: ${if (target) "an" else "aus"} (angefordert: ${on ?: "umschalten"})")
        val command = if (target) {
            BleCommand(EclipsBle.CMD_FRONT_LIGHT_ON, EclipsBle.CMD_REAR_LIGHT_ON)
        } else {
            BleCommand(EclipsBle.CMD_FRONT_LIGHT_OFF, EclipsBle.CMD_REAR_LIGHT_OFF)
        }
        commands.trySend(command)
        withTimeoutOrNull(EclipsBle.COMMAND_TIMEOUT_MS) { command.written.await() }
        // Ohne Antwort hier abschließen, damit der Befehl nicht doch noch verspätet geschrieben wird.
        command.written.complete(false)
        if (!command.written.await()) {
            Log.w(TAG, "Licht schalten: Lampe hat den Befehl nicht bestätigt")
            return SwitchResult.NO_RESPONSE
        }
        synchronized(light) { light.commanded(SystemClock.elapsedRealtime(), target) }
        LampState.updateLight(if (target) LightState.ON else LightState.OFF)
        return if (target) SwitchResult.ON else SwitchResult.OFF
    }

    /** Aktualisiert die ECLIPS-Kachel; welche Werte wann erscheinen, entscheidet [LampDisplay]. */
    private fun emitStatus(emitter: Emitter<DeviceEvent>, status: EclipsStatus) {
        emitter.onNext(OnConnectionStatus(ConnectionStatus.CONNECTED))
        LampState.lastSoc = SocSample(status.socPercent, SystemClock.elapsedRealtime())
        val current = status.batteryCurrentMa
        val (shown, phaseChanged) = synchronized(display) {
            display.update(SystemClock.elapsedRealtime(), status.socPercent, current, settings.capacityAh) to
                display.phaseChanged
        }
        if (phaseChanged) Log.i(TAG, "Wechsel Entladen ↔ nicht Entladen ($current mA): Mittelung neu gestartet")
        val (lightBefore, lightNow) = synchronized(light) {
            val before = light.state
            before to light.update(SystemClock.elapsedRealtime(), current, status.externalPower, status.usbConnected, status.frontLightOn, status.rearLightOn)
        }
        if (lightNow != lightBefore) Log.i(TAG, "Licht: $lightBefore → $lightNow ($current mA, FL=${status.raw["FL"]} RL=${status.raw["RL"]})")
        Log.d(TAG, "SOC ${status.socPercent}% iBat $current mA → angezeigt ${shown.socPercent}%, ${shown.runtimeMs?.div(60_000)} min")
        val diag = DIAG_FIELDS.joinToString(" ") { "$it=${status.raw[it]}" }
        if (diag != lastDiagFields) {
            lastDiagFields = diag
            Log.i(TAG, "Statusfelder geändert: $diag")
        }

        emitter.onNext(OnBatteryStatus(BatteryStatus.fromPercentage(status.socPercent)))
        // Datenpunkt hält das Feld „verbunden“; die Anzeige selbst kommt aus LampState.
        emitter.onNext(OnDataPoint(dataPoint(combinedTypeId, status.socPercent.toDouble())))
        LampState.update(
            LampReading(
                shown.socPercent,
                shown.runtimeMs,
                trendFor(current),
                usbConnected = status.usbConnected == true,
                light = lightNow,
            ),
        )
    }

    /** Leere Werte → Karoo zeigt „–“. */
    private fun emitNoData(emitter: Emitter<DeviceEvent>) {
        emitter.onNext(OnDataPoint(dataPoint(combinedTypeId, null)))
        clearReadings()
    }

    private fun clearReadings() {
        synchronized(display) { display.reset() }
        synchronized(light) { light.reset() }
        synchronized(recentCurrents) { recentCurrents.clear() }
        LampState.update(null)
    }

    /** iBat > +50 mA = Akku wird geladen (Dynamo/USB), < −50 mA = Akku wird entladen. */
    private fun trendFor(currentMa: Int?): Trend = synchronized(recentCurrents) {
        if (currentMa == null) return Trend.UNKNOWN
        recentCurrents.addLast(currentMa)
        while (recentCurrents.size > TREND_SAMPLES) recentCurrents.removeFirst()
        val avg = recentCurrents.average()
        when {
            avg > TREND_THRESHOLD_MA -> Trend.CHARGING
            avg < -TREND_THRESHOLD_MA -> Trend.DISCHARGING
            else -> Trend.BALANCED
        }
    }

    private fun dataPoint(typeId: String, value: Double?) = DataPoint(
        typeId,
        values = if (value == null) emptyMap() else mapOf(DataType.Field.SINGLE to value),
        sourceId = source.uid,
    )

    companion object {
        private const val TAG = "EclipsDevice"
        const val PREFIX = "eclips"
        private const val MIN_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val WATCHDOG_TICK_MS = 2_500L
        private const val STALE_AFTER_MS = 15_000L
        private const val RECONNECT_AFTER_MS = 30_000L
        /** Diagnose: so viele Rohdaten-Pakete pro Verbindung ins Log schreiben. */
        private const val RAW_LOG_LIMIT = 3
        /** Felder mit (noch) unklarer Bedeutung, deren Änderungen geloggt werden. */
        private val DIAG_FIELDS = listOf("Chg", "USB", "FL", "RL", "BL", "Power State", "Paired_Conn", "VAC1", "VAC2")
        private const val TREND_SAMPLES = 3          // 3 Blöcke à 5 s
        private const val TREND_THRESHOLD_MA = 50
    }
}
