package io.github.igrigat.karooeclipse.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.UUID

/** Ereignisse einer einzelnen GATT-Verbindung. Der Flow endet beim Trennen. */
sealed class GattEvent {
    /** Verbunden, MTU ausgehandelt, Notifications aktiv. */
    data class Subscribed(val mtu: Int) : GattEvent()
    class Data(val bytes: ByteArray) : GattEvent()
}

@SuppressLint("MissingPermission")
class EclipseBle(
    private val context: Context,
    /** Liefert den Kopplungscode (leer = keiner gesetzt). */
    private val pairingCode: () -> String,
) {
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    /**
     * Die Lampe verlangt beim Verbinden Bonding mit PIN/Passkey. Karoo zeigt keinen
     * Android-Kopplungsdialog, daher beantworten wir die Anfrage selbst mit dem Code
     * aus den Einstellungen.
     */
    private fun pairingReceiver(address: String) = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val device = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }
            if (device?.address != address) return
            val variant = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1)
            val code = pairingCode()
            Log.i(TAG, "Kopplungsanfrage von $address, Variante $variant, Code gesetzt: ${code.isNotEmpty()}")
            if (code.isEmpty()) return
            when (variant) {
                BluetoothDevice.PAIRING_VARIANT_PIN, PAIRING_VARIANT_PASSKEY -> {
                    val ok = device.setPin(code.toByteArray(Charsets.US_ASCII))
                    Log.i(TAG, "PIN gesendet: $ok")
                    if (ok) abortBroadcast()
                }
                else -> Log.w(TAG, "Kopplungsvariante $variant wird nicht automatisch beantwortet")
            }
        }
    }

    /** Scannt nach Geräten mit dem Namen [DEVICE_NAME]; liefert (Adresse, Name). */
    fun scan(): Flow<Pair<String, String>> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            Log.w(TAG, "Kein BLE-Scanner verfügbar (Bluetooth aus?)")
            close()
            return@callbackFlow
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result.device.address to (result.scanRecord?.deviceName ?: DEVICE_NAME))
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "Scan fehlgeschlagen: $errorCode")
                close()
            }
        }
        val filters = listOf(ScanFilter.Builder().setDeviceName(DEVICE_NAME).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    /**
     * Eine Verbindung: connect → requestMtu(247) → discoverServices → CCCD auf TX.
     * Der Flow endet (oder wirft), sobald die Verbindung weg ist; Reconnect macht der Aufrufer.
     */
    fun session(address: String): Flow<GattEvent> = callbackFlow {
        val device: BluetoothDevice = adapter?.getRemoteDevice(address)
            ?: throw IllegalStateException("Bluetooth nicht verfügbar")
        var mtu = 23

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                Log.i(TAG, "Verbindungsstatus $address: state=$newState status=$status")
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        if (!gatt.requestMtu(REQUESTED_MTU)) gatt.discoverServices()
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> close()
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, newMtu: Int, status: Int) {
                Log.i(TAG, "MTU $newMtu (status $status)")
                if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val tx = gatt.getService(NUS_SERVICE)?.getCharacteristic(NUS_TX)
                if (status != BluetoothGatt.GATT_SUCCESS || tx == null) {
                    close(IllegalStateException("NUS-TX nicht gefunden (status $status)"))
                    return
                }
                gatt.setCharacteristicNotification(tx, true)
                val cccd = tx.getDescriptor(CCCD) ?: run {
                    close(IllegalStateException("CCCD fehlt"))
                    return
                }
                val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeDescriptor(cccd, value)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = value
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                if (descriptor.uuid != CCCD) return
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    Log.i(TAG, "Notifications aktiv")
                    trySend(GattEvent.Subscribed(mtu))
                } else {
                    // z. B. 5/15 = Authentifizierung nötig → Bonding/Passkey erforderlich
                    close(IllegalStateException("CCCD-Schreiben fehlgeschlagen (status $status)"))
                }
            }

            // API 33+
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                if (characteristic.uuid == NUS_TX) trySend(GattEvent.Data(value))
            }

            // bis API 32
            @Deprecated("Deprecated in Java")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT < 33 && characteristic.uuid == NUS_TX) {
                    @Suppress("DEPRECATION")
                    trySend(GattEvent.Data(characteristic.value.copyOf()))
                }
            }
        }

        val receiver = pairingReceiver(address)
        val filter = IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST).apply {
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)

        Log.i(TAG, "Verbinde mit $address (Bond-Status ${device.bondState})")
        val gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        awaitClose {
            runCatching { context.unregisterReceiver(receiver) }
            Log.i(TAG, "Schließe GATT $address")
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    companion object {
        private const val TAG = "EclipseBle"
        const val DEVICE_NAME = "Canyon Power Supply"
        const val REQUESTED_MTU = 247

        /** BluetoothDevice.PAIRING_VARIANT_PASSKEY ist @hide. */
        private const val PAIRING_VARIANT_PASSKEY = 1
        val NUS_SERVICE: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val NUS_TX: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
