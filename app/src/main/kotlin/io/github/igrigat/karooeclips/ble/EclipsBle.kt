package io.github.igrigat.karooeclips.ble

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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.UUID

/** Ereignisse einer einzelnen GATT-Verbindung. Der Flow endet beim Trennen. */
sealed class GattEvent {
    /** Verbunden, MTU ausgehandelt, Notifications aktiv. */
    data class Subscribed(val mtu: Int) : GattEvent()
    class Data(val bytes: ByteArray) : GattEvent()
}

/**
 * Schaltbefehl aus einem oder mehreren Ein-Byte-Befehlen. [written] wird true, sobald die Lampe alle
 * bestätigt hat; ist es vorher abgeschlossen (Aufrufer hat aufgegeben), wird nichts mehr geschrieben.
 */
class BleCommand(vararg val codes: Byte) {
    val written = CompletableDeferred<Boolean>()
}

@SuppressLint("MissingPermission")
class EclipsBle(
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
        try {
            scanner.startScan(filters, settings, callback)
        } catch (e: SecurityException) {
            Log.w(TAG, "Scan nicht möglich, Bluetooth-Berechtigung fehlt: ${e.message}")
            close()
            return@callbackFlow
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Scan nicht möglich, Bluetooth aus: ${e.message}")
            close()
            return@callbackFlow
        }
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    /**
     * Eine Verbindung: connect → requestMtu(247) → discoverServices → CCCD auf TX.
     * Der Flow endet (oder wirft), sobald die Verbindung weg ist; Reconnect macht der Aufrufer.
     *
     * [commands]: Schaltbefehle (z. B. Licht an/aus), die nach dem Abo auf RX geschrieben werden.
     * Sie laufen mit der 5-s-Abfrage durch dieselbe Schreib-Warteschlange, weil Android nur einen
     * GATT-Schreibvorgang gleichzeitig zulässt.
     */
    fun session(address: String, commands: ReceiveChannel<BleCommand>): Flow<GattEvent> = callbackFlow {
        val device: BluetoothDevice = adapter?.getRemoteDevice(address)
            ?: throw IllegalStateException("Bluetooth nicht verfügbar")
        var mtu = 23
        var rx: BluetoothGattCharacteristic? = null
        var pollJob: Job? = null
        var writerJob: Job? = null
        var commandJob: Job? = null
        val writes = Channel<BleCommand>(Channel.UNLIMITED)
        val writeDone = Channel<Int>(Channel.CONFLATED)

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
                val service = gatt.getService(NUS_SERVICE)
                val tx = service?.getCharacteristic(NUS_TX)
                rx = service?.getCharacteristic(NUS_RX)
                if (status != BluetoothGatt.GATT_SUCCESS || tx == null || rx == null) {
                    close(IllegalStateException("NUS-TX/RX nicht gefunden (status $status)"))
                    return
                }
                gatt.setCharacteristicNotification(tx, true)
                val cccd = tx.getDescriptor(CCCD) ?: run {
                    close(IllegalStateException("CCCD fehlt"))
                    return
                }
                // NUS-TX ist normalerweise Notify; falls die Lampe nur Indicate anbietet, das nehmen.
                val props = tx.properties
                val value = if (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0 &&
                    props and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
                ) {
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                } else {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                }
                Log.i(TAG, "TX-Properties 0x${props.toString(16)}, CCCD-Wert ${value.joinToString { "%02x".format(it) }}")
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
                    val rxChar = rx ?: return
                    writerJob?.cancel()
                    writerJob = launch {
                        for (cmd in writes) {
                            if (cmd.codes.singleOrNull() == CMD_GET_DEVICE_INFO) {
                                // Abfrage: nicht wiederholen, die nächste kommt ohnehin in 5 s.
                                writeDone.tryReceive()
                                if (writeCommand(gatt, rxChar, CMD_GET_DEVICE_INFO)) {
                                    withTimeoutOrNull(WRITE_TIMEOUT_MS) { writeDone.receive() }
                                } else {
                                    Log.w(TAG, "Statusabfrage konnte nicht geschrieben werden")
                                }
                            } else {
                                val ok = withTimeoutOrNull(COMMAND_TIMEOUT_MS) {
                                    cmd.codes.all { code -> writeUntilConfirmed(gatt, rxChar, code, cmd, writeDone) }
                                } ?: false
                                cmd.written.complete(ok)
                            }
                        }
                    }
                    // Die Lampe sendet nur auf Anfrage: wie die Canyon-App alle 5 s GET_DEVICE_INFO schicken.
                    pollJob?.cancel()
                    pollJob = launch {
                        while (isActive) {
                            writes.trySend(BleCommand(CMD_GET_DEVICE_INFO))
                            delay(POLL_INTERVAL_MS)
                        }
                    }
                    commandJob?.cancel()
                    commandJob = launch {
                        for (cmd in commands) {
                            writes.trySend(cmd)
                            // Gleich danach den Status abfragen, damit die Kachel nicht 5 s auf FL/RL wartet.
                            writes.trySend(BleCommand(CMD_GET_DEVICE_INFO))
                        }
                    }
                } else {
                    // z. B. 5/15 = Authentifizierung nötig → Bonding/Passkey erforderlich
                    close(IllegalStateException("CCCD-Schreiben fehlgeschlagen (status $status)"))
                }
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (characteristic.uuid == NUS_RX) writeDone.trySend(status)
            }

            override fun onServiceChanged(gatt: BluetoothGatt) {
                Log.w(TAG, "Lampe meldet geänderte GATT-Tabelle (Service Changed)")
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
            pollJob?.cancel()
            commandJob?.cancel()
            writerJob?.cancel()
            writes.close()
            runCatching { context.unregisterReceiver(receiver) }
            Log.i(TAG, "Schließe GATT $address")
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    /**
     * Schreibt [code] so lange erneut, bis die Lampe ihn bestätigt (Android lehnt Schreibvorgänge ab, solange
     * der vorherige läuft). false, wenn der Aufrufer von [cmd] inzwischen aufgegeben hat.
     */
    private suspend fun writeUntilConfirmed(
        gatt: BluetoothGatt,
        rx: BluetoothGattCharacteristic,
        code: Byte,
        cmd: BleCommand,
        writeDone: ReceiveChannel<Int>,
    ): Boolean {
        while (cmd.written.isActive) {
            writeDone.tryReceive()
            if (writeCommand(gatt, rx, code)) {
                val status = writeDone.receive()
                Log.i(TAG, "Befehl 0x%02x geschrieben, Status %d".format(code, status))
                if (status == BluetoothGatt.GATT_SUCCESS) return true
            } else {
                Log.w(TAG, "Befehl 0x%02x nicht angenommen, neuer Versuch".format(code))
            }
            delay(WRITE_RETRY_MS)
        }
        return false
    }

    /**
     * Schreibt einen Ein-Byte-Befehl auf RX (z. B. GET_DEVICE_INFO; die Antwort kommt als Notification
     * auf TX). false, wenn Android den Schreibvorgang nicht annimmt.
     */
    private fun writeCommand(gatt: BluetoothGatt, rx: BluetoothGattCharacteristic, command: Byte): Boolean {
        val cmd = byteArrayOf(command)
        return if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeCharacteristic(rx, cmd, rx.writeType) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            rx.value = cmd
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(rx)
        }
    }

    companion object {
        private const val TAG = "EclipsBle"
        const val DEVICE_NAME = "Canyon Power Supply"
        const val REQUESTED_MTU = 247

        /**
         * Befehle der Lampe (je 1 Byte auf RX), aus der Canyon-App (Android 8.6.0) ermittelt:
         * GET_DEVICE_INFO 14, Frontlicht an 3 / aus 4, Rücklicht an 5 / aus 6.
         */
        private const val CMD_GET_DEVICE_INFO: Byte = 0x0E
        const val CMD_FRONT_LIGHT_ON: Byte = 0x03
        const val CMD_FRONT_LIGHT_OFF: Byte = 0x04
        const val CMD_REAR_LIGHT_ON: Byte = 0x05
        const val CMD_REAR_LIGHT_OFF: Byte = 0x06
        private const val POLL_INTERVAL_MS = 5_000L
        /** So lange auf onCharacteristicWrite warten, bevor der nächste Befehl geschrieben wird. */
        private const val WRITE_TIMEOUT_MS = 1_000L
        private const val WRITE_RETRY_MS = 200L
        /** So lange wird ein Schaltbefehl insgesamt versucht; danach gilt er als gescheitert. */
        const val COMMAND_TIMEOUT_MS = 4_000L

        /** BluetoothDevice.PAIRING_VARIANT_PASSKEY ist @hide. */
        private const val PAIRING_VARIANT_PASSKEY = 1
        val NUS_SERVICE: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val NUS_RX: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
        val NUS_TX: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
