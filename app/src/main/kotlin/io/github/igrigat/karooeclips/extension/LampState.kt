package io.github.igrigat.karooeclips.extension

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Energiebilanz des Lampenakkus (aus geglättetem iBat). */
enum class Trend { CHARGING, DISCHARGING, BALANCED, UNKNOWN }

/** Letzter Messwert der Lampe; runtimeMs ist bereits auf ganze Minuten gerundet, null = unbekannt. */
data class LampReading(
    val socPercent: Int,
    val runtimeMs: Long?,
    val trend: Trend = Trend.UNKNOWN,
    /**
     * Etwas hängt am USB-Anschluss der Lampe (Verbraucher oder Ladegerät).
     * Die Richtung zeigt der Lade-/Entlade-Pfeil.
     */
    val usbConnected: Boolean = false,
)

/**
 * Prozessweiter Zustand für die kombinierte Kachel: [EclipsDevice] schreibt, [CombinedDataType] liest.
 * Beides läuft im selben Extension-Prozess.
 */
object LampState {
    private val mutable = MutableStateFlow<LampReading?>(null)
    val reading: StateFlow<LampReading?> = mutable

    fun update(reading: LampReading?) {
        mutable.value = reading
    }
}
