package io.github.igrigat.karooeclips.core

/** Ob das Licht der Lampe leuchtet. */
enum class LightState { ON, OFF, UNKNOWN }

/**
 * Erkennt, ob das Licht an ist. Die Felder `FL`/`RL` taugen dafür nicht: Bei der Probefahrt am
 * 04.12.2026 blieben sie 1, obwohl das Licht per Taste am Lenker aus war. Vermutlich zeigen sie
 * nur den per App/Befehl (0x03–0x06) gesetzten Zustand. Deshalb gilt:
 *
 * - `FL` und `RL` beide 0 → aus (gesperrt: per Befehl 0x04/0x06 oder Schlafzustand der Lampe).
 * - Wechsel von „beide 0“ auf freigegeben → an: Die Lampe wacht (Dynamo) bzw. entsperrt (0x03/0x05)
 *   immer mit Licht im Tagfahrlichtmodus auf (Garagentest 04.12.2026).
 * - Akkustrom unter −[onThresholdMa] → an (Ruhestrom ≈ −26 mA, Tagfahrlicht ≈ −350 mA).
 *   Hängt etwas am USB-Ausgang (≈ −150…−180 mA zusätzlich), gilt die höhere Schwelle [usbOnThresholdMa].
 * - Kein Laden (Dynamo/Kabel) und Strom über der Schwelle → aus.
 * - Lädt Dynamo oder Kabel, verrät der Strom nichts über das Licht → letzter Zustand bleibt.
 *   Nach einem eigenen Schaltbefehl ist das der befohlene Zustand ([commanded]).
 * - Nach einem Schaltbefehl gilt [holdMs] lang der befohlene Zustand: Die Lampe braucht nach `0x03`
 *   rund 5 s, bis Strom fließt (Garagentest 04.12.2026: −8 mA, dann −400 mA).
 *   Nach „aus“ endet die Haltezeit, sobald die Lampe die Sperre (`FL`=`RL`=0) bestätigt.
 *
 * Nicht threadsicher; der Aufrufer synchronisiert.
 */
class LightDetector(
    private val onThresholdMa: Int = 80,
    private val usbOnThresholdMa: Int = 280,
    private val holdMs: Long = 8_000,
) {
    private var holdUntil = Long.MIN_VALUE
    private var wasLocked = false

    var state: LightState = LightState.UNKNOWN
        private set

    fun update(
        nowMs: Long,
        currentMa: Int?,
        externalPower: Boolean?,
        usbConnected: Boolean?,
        frontFlag: Boolean?,
        rearFlag: Boolean?,
    ): LightState {
        val locked = frontFlag == false && rearFlag == false
        val unlocked = wasLocked && (frontFlag == true || rearFlag == true)
        if (frontFlag != null || rearFlag != null) wasLocked = locked
        val holding = nowMs < holdUntil
        if (holding && state == LightState.OFF) {
            // Ein verspäteter Block von vor dem Aus-Befehl (FL/RL noch 1) darf nicht als Aufwachen gelten.
            if (locked) holdUntil = Long.MIN_VALUE
            return state
        }
        if (unlocked) {
            state = LightState.ON
            return state
        }
        if (holding) return state
        val threshold = if (usbConnected == true) usbOnThresholdMa else onThresholdMa
        state = when {
            locked -> LightState.OFF
            currentMa == null -> state
            currentMa < -threshold -> LightState.ON
            externalPower != true && currentMa <= CHARGE_THRESHOLD_MA -> LightState.OFF
            else -> state
        }
        return state
    }

    /** Nach einem eigenen Schaltbefehl: den befohlenen Zustand annehmen, bis die Messung etwas anderes zeigt. */
    fun commanded(nowMs: Long, on: Boolean) {
        state = if (on) LightState.ON else LightState.OFF
        holdUntil = nowMs + holdMs
    }

    fun reset() {
        state = LightState.UNKNOWN
        holdUntil = Long.MIN_VALUE
        wasLocked = false
    }

    private companion object {
        /** Darüber wird geladen, auch wenn `Chg` (noch) 0 meldet. */
        const val CHARGE_THRESHOLD_MA = 50
    }
}
