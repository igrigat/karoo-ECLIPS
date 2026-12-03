package io.github.igrigat.karooeclips.extension

import android.util.Log
import io.github.igrigat.karooeclips.Settings
import io.github.igrigat.karooeclips.ble.EclipsBle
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

class EclipsExtension : KarooExtension(EXTENSION_ID, "0.1.0") {
    private val karooSystem by lazy { KarooSystemService(this) }
    private val ble by lazy { EclipsBle(this) { settings.pairingCode } }
    private val settings by lazy { Settings(this) }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val devices = ConcurrentHashMap<String, EclipsDevice>()

    override val types by lazy {
        listOf(SocDataType(extension), RuntimeDataType(extension), CombinedDataType(extension))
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
        val address = uid.removePrefix("${EclipsDevice.PREFIX}-")
        devices.getOrPut(uid) { newDevice(address, null) }.connect(emitter)
    }

    override fun onDestroy() {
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
    }
}
