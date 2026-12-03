package io.github.igrigat.karooeclips.extension

import android.os.SystemClock
import android.util.Log
import io.github.igrigat.karooeclips.Settings
import io.github.igrigat.karooeclips.ble.EclipsBle
import io.github.igrigat.karooeclips.ble.GattEvent
import io.github.igrigat.karooeclips.core.EclipsStatus
import io.github.igrigat.karooeclips.core.RuntimeEstimator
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Die Lampe als Karoo-Sensor. Hält die BLE-Verbindung (mit Reconnect/Backoff) und
 * liefert SOC und Restlaufzeit als Datenpunkte.
 */
class EclipsDevice(
    private val ble: EclipsBle,
    private val settings: Settings,
    extension: String,
    private val address: String,
    name: String?,
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val socTypeId = DataType.dataTypeId(extension, SocDataType.TYPE_ID)
    private val runtimeTypeId = DataType.dataTypeId(extension, RuntimeDataType.TYPE_ID)
    private val combinedTypeId = DataType.dataTypeId(extension, CombinedDataType.TYPE_ID)

    /** Zuletzt gemeldete (gerundete) Restlaufzeit; wird nur einmal pro Minute erneuert. */
    @Volatile private var lastRuntimeMs: Long? = null
    @Volatile private var lastRuntimeEmitAt = 0L
    @Volatile private var lastCurrentMa: Int? = null

    /** Letzte iBat-Werte (mA) für den Lade-/Entlade-Pfeil, geglättet über ~15 s. */
    private val recentCurrents = ArrayDeque<Int>()

    /** Diagnose: zuletzt geloggte Statusfelder, damit nur Änderungen ins Log gehen. */
    @Volatile private var lastDiagFields: String? = null

    val source = Device(
        extension,
        "$PREFIX-$address",
        listOf(socTypeId, runtimeTypeId, combinedTypeId),
        name ?: EclipsBle.DEVICE_NAME,
    )

    fun connect(emitter: Emitter<DeviceEvent>) {
        val job = scope.launch {
            val parser = StatusParser()
            val estimator = RuntimeEstimator()
            var backoffMs = MIN_BACKOFF_MS
            while (isActive) {
                emitter.onNext(OnConnectionStatus(ConnectionStatus.SEARCHING))
                parser.reset()
                estimator.reset()
                try {
                    runSession(emitter, parser, estimator) { backoffMs = MIN_BACKOFF_MS }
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
        emitter.setCancellable { job.cancel() }
    }

    /** Läuft, bis die Verbindung abbricht oder der Watchdog sie wegen fehlender Daten beendet. */
    private suspend fun runSession(
        emitter: Emitter<DeviceEvent>,
        parser: StatusParser,
        estimator: RuntimeEstimator,
        onSubscribed: () -> Unit,
    ) = coroutineScope {
        val lastData = AtomicLong(SystemClock.elapsedRealtime())
        val stale = AtomicBoolean(false)
        var rawLogCount = 0

        val session = launch {
            ble.session(address).collect { event ->
                when (event) {
                    is GattEvent.Subscribed -> {
                        Log.i(TAG, "Abo aktiv, MTU ${event.mtu}")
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
                            emitStatus(emitter, estimator, status)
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
        session.join()
        watchdog.cancel()
    }

    /**
     * SOC geht bei jedem Block raus. Die Restlaufzeit (auf ganze Minuten gerundet) wird sofort gemeldet,
     * wenn sie zwischen „–“ und einem Wert wechselt, ansonsten höchstens einmal pro Minute.
     * Gemittelt wird über alle Blöcke. Beginnt eine Entladung (vorher Laden, Dynamo deckt den Verbrauch
     * oder nur Ruhestrom, jetzt < −50 mA), startet die Mittelung neu. Sonst verfälschen die Werte davor
     * den ersten angezeigten Wert, der dann eine Minute stehen bleibt (Test 03.12.2026: 15:41 h statt ~2,6 h).
     */
    private fun emitStatus(emitter: Emitter<DeviceEvent>, estimator: RuntimeEstimator, status: EclipsStatus) {
        emitter.onNext(OnConnectionStatus(ConnectionStatus.CONNECTED))
        val now = SystemClock.elapsedRealtime()
        status.batteryCurrentMa?.let { current ->
            val previous = lastCurrentMa
            if (previous != null && previous >= -TREND_THRESHOLD_MA && current < -TREND_THRESHOLD_MA) {
                Log.i(TAG, "Entladung beginnt ($previous → $current mA): Mittelung der Restlaufzeit neu gestartet")
                estimator.reset()
            }
            lastCurrentMa = current
            estimator.addSample(now, current)
        }
        val remainingMs = estimator.remainingMs(settings.capacityAh, status.socPercent)
        Log.d(TAG, "SOC ${status.socPercent}% iBat ${status.batteryCurrentMa} mA → Rest ${remainingMs?.div(60_000)} min")
        val diag = DIAG_FIELDS.joinToString(" ") { "$it=${status.raw[it]}" }
        if (diag != lastDiagFields) {
            lastDiagFields = diag
            Log.i(TAG, "Statusfelder geändert: $diag")
        }

        emitter.onNext(OnBatteryStatus(BatteryStatus.fromPercentage(status.socPercent)))
        emitter.onNext(OnDataPoint(dataPoint(socTypeId, status.socPercent.toDouble())))
        val roundedMs = remainingMs?.let { ((it + 30_000) / 60_000) * 60_000 }
        val availabilityChanged = (roundedMs == null) != (lastRuntimeMs == null)
        if (lastRuntimeEmitAt == 0L || availabilityChanged || now - lastRuntimeEmitAt >= RUNTIME_UPDATE_MS) {
            lastRuntimeEmitAt = now
            lastRuntimeMs = roundedMs
            emitter.onNext(OnDataPoint(dataPoint(runtimeTypeId, roundedMs?.toDouble())))
        }
        // Kombinierte Kachel: Datenpunkt hält das Feld „verbunden“, Anzeige kommt aus LampState.
        emitter.onNext(OnDataPoint(dataPoint(combinedTypeId, status.socPercent.toDouble())))
        LampState.update(
            LampReading(
                status.socPercent,
                lastRuntimeMs,
                trendFor(status.batteryCurrentMa),
                usbConnected = status.usbConnected == true,
            ),
        )
    }

    /** Leere Werte → Karoo zeigt „–“. */
    private fun emitNoData(emitter: Emitter<DeviceEvent>) {
        emitter.onNext(OnDataPoint(dataPoint(socTypeId, null)))
        emitter.onNext(OnDataPoint(dataPoint(runtimeTypeId, null)))
        emitter.onNext(OnDataPoint(dataPoint(combinedTypeId, null)))
        lastRuntimeMs = null
        lastRuntimeEmitAt = 0L
        lastCurrentMa = null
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
        private const val RUNTIME_UPDATE_MS = 60_000L
        /** Felder mit (noch) unklarer Bedeutung, deren Änderungen geloggt werden. */
        private val DIAG_FIELDS = listOf("Chg", "USB", "FL", "RL", "BL", "Power State", "Paired_Conn", "VAC1", "VAC2")
        private const val TREND_SAMPLES = 3          // 3 Blöcke à 5 s
        private const val TREND_THRESHOLD_MA = 50
    }
}
