package io.github.igrigat.karooeclips.extension

import android.os.SystemClock
import android.util.Log
import io.github.igrigat.karooeclips.R
import io.github.igrigat.karooeclips.Settings
import io.github.igrigat.karooeclips.ble.EclipsBle
import io.github.igrigat.karooeclips.core.LightState
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.Device
import io.hammerhead.karooext.models.DeviceEvent
import io.hammerhead.karooext.models.InRideAlert
import io.hammerhead.karooext.models.ReleaseBluetooth
import io.hammerhead.karooext.models.RequestBluetooth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

class EclipsExtension : KarooExtension(EXTENSION_ID, "0.1.0") {
    private val karooSystem by lazy { KarooSystemService(this) }
    private val ble by lazy { EclipsBle(this) { settings.pairingCode } }
    private val settings by lazy { Settings(this) }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val devices = ConcurrentHashMap<String, EclipsDevice>()
    private val rideEndReporter by lazy { RideEndReporter(karooSystem, settings) }

    override val types by lazy {
        listOf(CombinedDataType(extension))
    }

    /** Letzter angenommener Tipp; der Karoo meldet jeden Tipp doppelt (~150 ms Abstand). */
    @Volatile private var lastTapAt = 0L

    /** Belegt, solange ein Schaltbefehl auf die Bestätigung der Lampe wartet. */
    private val switchLock = Mutex()

    override fun onCreate() {
        super.onCreate()
        instance = this
        karooSystem.connect { connected ->
            if (connected) {
                Log.i(TAG, "Mit Karoo-System verbunden")
                karooSystem.dispatch(RequestBluetooth(extension))
                rideEndReporter.start()
            }
        }
    }

    override fun startScan(emitter: Emitter<Device>) {
        val job = scope.launch {
            val seen = mutableSetOf<String>()
            ble.scan().collect { (address, name) ->
                if (seen.add(address)) {
                    Log.i(TAG, "Gefunden: $address ($name)")
                    val device = devices.getOrPut(uidFor(address)) { newDevice(address, name) }
                    emitter.onNext(device.source)
                }
            }
        }
        emitter.setCancellable { job.cancel() }
    }

    override fun connectDevice(uid: String, emitter: Emitter<DeviceEvent>) {
        Log.i(TAG, "connectDevice $uid")
        val address = uid.removePrefix("${EclipsDevice.PREFIX}-")
        devices.getOrPut(uid) { newDevice(address, null) }.connect(emitter)
    }

    /**
     * Bonus Actions (in extension_info.xml): Licht an/aus/umschalten. Der Karoo ruft das auf, wenn der
     * Fahrer die Aktion auslöst, z. B. über eine damit belegte Taste. Kurze Rückmeldung als Einblendung.
     */
    override fun onBonusAction(actionId: String) {
        Log.i(TAG, "Bonus Action $actionId")
        val on = when (actionId) {
            ACTION_LIGHT_TOGGLE -> null
            ACTION_LIGHT_ON -> true
            ACTION_LIGHT_OFF -> false
            else -> {
                Log.w(TAG, "Unbekannte Bonus Action $actionId")
                return
            }
        }
        scope.launch { switchLock.withLock { switchLight(on) } }
    }

    /**
     * Tipp auf die ECLIPS-Kachel: schaltet um (Nutzerwunsch 04.12.2026: keine Bestätigung per zweitem Tipp).
     */
    fun onTileTap() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTapAt < TAP_DEBOUNCE_MS) {
            Log.d(TAG, "Kachel angetippt: Doppelmeldung ignoriert")
            return
        }
        lastTapAt = now
        if (switchLock.isLocked) {
            Log.i(TAG, "Kachel angetippt: ignoriert, voriger Schaltbefehl läuft noch")
            return
        }
        scope.launch {
            switchLock.withLock {
                val wouldTurnOff = devices.values.any { it.isConnected && it.lightState == LightState.ON }
                Log.i(TAG, "Kachel angetippt: ${if (wouldTurnOff) "aus" else "an"}")
                switchLight(!wouldTurnOff)
            }
        }
    }

    /** Schaltet alle verbundenen Lampen und meldet das Ergebnis erst, wenn es feststeht. */
    private suspend fun switchLight(on: Boolean?) {
        val results = devices.values.map { it.switchLight(on) }.filter { it != SwitchResult.NOT_CONNECTED }
        alert(
            when {
                results.isEmpty() -> SwitchResult.NOT_CONNECTED
                SwitchResult.NO_RESPONSE in results -> SwitchResult.NO_RESPONSE
                else -> results.first()
            },
        )
    }

    /** Kurze Einblendung mit dem Ergebnis; Fehler in Rot. */
    private fun alert(result: SwitchResult) {
        val title = when (result) {
            SwitchResult.ON -> R.string.alert_light_on
            SwitchResult.OFF -> R.string.alert_light_off
            SwitchResult.NOT_CONNECTED -> R.string.alert_not_connected
            SwitchResult.NO_RESPONSE -> R.string.alert_no_response
        }
        val success = result == SwitchResult.ON || result == SwitchResult.OFF
        karooSystem.dispatch(
            InRideAlert(
                id = "eclips-light",
                icon = R.drawable.ic_light,
                title = getString(title),
                detail = null,
                autoDismissMs = ALERT_DISMISS_MS,
                backgroundColor = if (success) R.color.alert_background else R.color.alert_error,
                textColor = R.color.lamp_text,
            ),
        )
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        rideEndReporter.stop()
        scope.cancel()
        devices.values.forEach { it.close() }
        karooSystem.dispatch(ReleaseBluetooth(extension))
        karooSystem.disconnect()
        super.onDestroy()
    }

    private fun newDevice(address: String, name: String?) =
        EclipsDevice(ble, settings, extension, address, name)

    private fun uidFor(address: String) = "${EclipsDevice.PREFIX}-$address"

    companion object {
        private const val TAG = "EclipsExtension"
        const val EXTENSION_ID = "eclips"
        const val ACTION_LIGHT_TOGGLE = "light-toggle"
        const val ACTION_LIGHT_ON = "light-on"
        const val ACTION_LIGHT_OFF = "light-off"
        private const val ALERT_DISMISS_MS = 2_500L
        private const val TAP_DEBOUNCE_MS = 600L

        /** Laufende Extension, für [TileTapReceiver] (gleicher Prozess). */
        @Volatile var instance: EclipsExtension? = null
            private set
    }
}
