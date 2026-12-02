package io.github.igrigat.karooeclipse.extension

import android.os.SystemClock
import android.util.Log
import io.github.igrigat.karooeclipse.Settings
import io.github.igrigat.karooeclipse.ble.EclipseBle
import io.github.igrigat.karooeclipse.ble.GattEvent
import io.github.igrigat.karooeclipse.core.EclipseStatus
import io.github.igrigat.karooeclipse.core.RuntimeEstimator
import io.github.igrigat.karooeclipse.core.StatusParser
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
class EclipseDevice(
    private val ble: EclipseBle,
    private val settings: Settings,
    extension: String,
    private val address: String,
    name: String?,
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val socTypeId = DataType.dataTypeId(extension, SocDataType.TYPE_ID)
    private val runtimeTypeId = DataType.dataTypeId(extension, RuntimeDataType.TYPE_ID)

    val source = Device(
        extension,
        "$PREFIX-$address",
        listOf(socTypeId, runtimeTypeId),
        name ?: EclipseBle.DEVICE_NAME,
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

        val session = launch {
            ble.session(address).collect { event ->
                when (event) {
                    is GattEvent.Subscribed -> {
                        Log.i(TAG, "Abo aktiv, MTU ${event.mtu}")
                        lastData.set(SystemClock.elapsedRealtime())
                        onSubscribed()
                    }
                    is GattEvent.Data -> parser.feed(event.bytes).forEach { status ->
                        lastData.set(SystemClock.elapsedRealtime())
                        stale.set(false)
                        emitStatus(emitter, estimator, status)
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

    private fun emitStatus(emitter: Emitter<DeviceEvent>, estimator: RuntimeEstimator, status: EclipseStatus) {
        emitter.onNext(OnConnectionStatus(ConnectionStatus.CONNECTED))
        status.batteryCurrentMa?.let { estimator.addSample(SystemClock.elapsedRealtime(), it) }
        val remainingMs = estimator.remainingMs(settings.capacityAh, status.socPercent)
        Log.d(TAG, "SOC ${status.socPercent}% iBat ${status.batteryCurrentMa} mA → Rest ${remainingMs?.div(60_000)} min")

        emitter.onNext(OnBatteryStatus(BatteryStatus.fromPercentage(status.socPercent)))
        emitter.onNext(OnDataPoint(dataPoint(socTypeId, status.socPercent.toDouble())))
        emitter.onNext(OnDataPoint(dataPoint(runtimeTypeId, remainingMs?.toDouble())))
    }

    /** Leere Werte → Karoo zeigt „–“. */
    private fun emitNoData(emitter: Emitter<DeviceEvent>) {
        emitter.onNext(OnDataPoint(dataPoint(socTypeId, null)))
        emitter.onNext(OnDataPoint(dataPoint(runtimeTypeId, null)))
    }

    private fun dataPoint(typeId: String, value: Double?) = DataPoint(
        typeId,
        values = if (value == null) emptyMap() else mapOf(DataType.Field.SINGLE to value),
        sourceId = source.uid,
    )

    companion object {
        private const val TAG = "EclipseDevice"
        const val PREFIX = "eclipse"
        private const val MIN_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val WATCHDOG_TICK_MS = 2_500L
        private const val STALE_AFTER_MS = 15_000L
        private const val RECONNECT_AFTER_MS = 30_000L
    }
}
