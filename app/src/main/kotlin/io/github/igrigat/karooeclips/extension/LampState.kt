package io.github.igrigat.karooeclips.extension

import io.github.igrigat.karooeclips.core.LightState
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
    /** Licht an/aus, erkannt über den Strom bzw. nach eigenem Schaltbefehl (siehe LightDetector). */
    val light: LightState = LightState.UNKNOWN,
)

/** Zuletzt gemessener Akkustand; [atMs] = elapsedRealtime des Statusblocks. */
data class SocSample(val percent: Int, val atMs: Long)

/**
 * Prozessweiter Zustand für die kombinierte Kachel: [EclipsDevice] schreibt, [CombinedDataType] liest.
 * Beides läuft im selben Extension-Prozess.
 */
object LampState {
    private val mutable = MutableStateFlow<LampReading?>(null)
    val reading: StateFlow<LampReading?> = mutable

    /**
     * Letzte Messung samt Zeitpunkt, bleibt bei Verbindungsverlust erhalten. Getrennt von [reading], weil
     * ein StateFlow gleiche Werte nicht erneut meldet und der Zeitpunkt sonst veraltet.
     */
    @Volatile var lastSoc: SocSample? = null

    fun update(reading: LampReading?) {
        mutable.value = reading
    }

    /** Nur den Lichtzustand ändern (nach einem Schaltbefehl), übrige Werte bleiben. */
    fun updateLight(light: LightState) {
        mutable.value = mutable.value?.copy(light = light)
    }
}
