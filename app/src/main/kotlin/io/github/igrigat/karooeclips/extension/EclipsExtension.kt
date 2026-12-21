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
import java.util.concurrent.ConcurrentHashMap

class EclipsExtension : KarooExtension(EXTENSION_ID, "0.1.0") {
    private val karooSystem by lazy { KarooSystemService(this) }
    private val ble by lazy { EclipsBle(this) { settings.pairingCode } }
    private val settings by lazy { Settings(this) }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val devices = ConcurrentHashMap<String, EclipsDevice>()
    private val rideEndReporter by lazy { RideEndReporter(karooSystem, settings, scope) }

    override val types by lazy {
        listOf(CombinedDataType(extension))
    }

    /** Letzter angenommener Tipp; der Karoo meldet jeden Tipp doppelt (~150 ms Abstand). */
    @Volatile private var lastTapAt = 0L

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
        switchLight(on)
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
        val connected = devices.values.filter { it.isConnected }
        if (connected.isEmpty()) {
            Log.i(TAG, "Kachel angetippt: keine Lampe verbunden")
            alert(null)
            return
        }
        val wouldTurnOff = connected.any { it.lightState == LightState.ON }
        Log.i(TAG, "Kachel angetippt: ${if (wouldTurnOff) "aus" else "an"}")
        switchLight(!wouldTurnOff)
    }

    private fun switchLight(on: Boolean?) {
        // Gibt es mehrere gekoppelte Lampen, alle schalten; die erste verbundene bestimmt die Meldung.
        val result = devices.values.mapNotNull { it.switchLight(on) }.firstOrNull()
        val title = when (result) {
            LightState.ON -> R.string.alert_light_on
            LightState.OFF -> R.string.alert_light_off
            else -> null
        }
        alert(title)
    }

    /** Kurze Einblendung; [title] null = „nicht verbunden“ (rot). */
    private fun alert(title: Int?) {
        karooSystem.dispatch(
            InRideAlert(
                id = "eclips-light",
                icon = R.drawable.ic_light,
                title = getString(title ?: R.string.alert_not_connected),
                detail = null,
                autoDismissMs = ALERT_DISMISS_MS,
                backgroundColor = if (title == null) R.color.alert_error else R.color.alert_background,
                textColor = R.color.lamp_text,
            ),
        )
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        rideEndReporter.stop()
        scope.cancel()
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
