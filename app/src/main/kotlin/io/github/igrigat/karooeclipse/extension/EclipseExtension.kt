package io.github.igrigat.karooeclipse.extension

import android.util.Log
import io.github.igrigat.karooeclipse.Settings
import io.github.igrigat.karooeclipse.ble.EclipseBle
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.Device
import io.hammerhead.karooext.models.DeviceEvent
import io.hammerhead.karooext.models.ReleaseBluetooth
import io.hammerhead.karooext.models.RequestBluetooth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class EclipseExtension : KarooExtension(EXTENSION_ID, "0.1.0") {
    private val karooSystem by lazy { KarooSystemService(this) }
    private val ble by lazy { EclipseBle(this) { settings.pairingCode } }
    private val settings by lazy { Settings(this) }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val devices = ConcurrentHashMap<String, EclipseDevice>()

    override val types by lazy {
        listOf(SocDataType(extension), RuntimeDataType(extension))
    }

    override fun onCreate() {
        super.onCreate()
        karooSystem.connect { connected ->
            if (connected) {
                Log.i(TAG, "Mit Karoo-System verbunden")
                karooSystem.dispatch(RequestBluetooth(extension))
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
        val address = uid.removePrefix("${EclipseDevice.PREFIX}-")
        devices.getOrPut(uid) { newDevice(address, null) }.connect(emitter)
    }

    override fun onDestroy() {
        scope.cancel()
        karooSystem.dispatch(ReleaseBluetooth(extension))
        karooSystem.disconnect()
        super.onDestroy()
    }

    private fun newDevice(address: String, name: String?) =
        EclipseDevice(ble, settings, extension, address, name)

    private fun uidFor(address: String) = "${EclipseDevice.PREFIX}-$address"

    companion object {
        private const val TAG = "EclipseExtension"
        const val EXTENSION_ID = "eclipse"
    }
}
