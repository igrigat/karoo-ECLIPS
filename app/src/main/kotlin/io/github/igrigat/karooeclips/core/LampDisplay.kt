package io.github.igrigat.karooeclips.core

/**
 * Entscheidet, welche Werte (Akku-% und Restlaufzeit) die Kachel zeigt.
 *
 * - Beginnt oder endet eine Entladung (Strom kreuzt −[thresholdMa]), startet die Mittelung neu.
 *   Damit verfälschen Werte aus der vorigen Phase (Laden, Dynamo, Licht aus) die Laufzeit nicht,
 *   und „–“ erscheint sofort, sobald nicht mehr entladen wird.
 * - In den ersten [warmUpMs] einer Entladung wird bei jedem Block aktualisiert, weil die Lampe
 *   beim Einschalten erst hochfährt (Test 03.12.2026: erster Block −394 mA statt −830 mA → 3:49 h statt 1:45 h).
 * - Sonst höchstens alle [updateIntervalMs]; der Wechsel zwischen „–“ und einem Wert sofort.
 *
 * Nicht threadsicher; der Aufrufer synchronisiert.
 */
class LampDisplay(
    private val estimator: RuntimeEstimator = RuntimeEstimator(),
    private val thresholdMa: Int = 50,
    private val updateIntervalMs: Long = 60_000,
    private val warmUpMs: Long = 60_000,
) {
    data class Shown(val socPercent: Int, val runtimeMs: Long?)

    /** Zuletzt angezeigte Werte oder null vor dem ersten Block. */
    var shown: Shown? = null
        private set

    /** true, wenn der letzte [update] einen Wechsel Entladen ↔ nicht Entladen erkannt hat (für das Log). */
    var phaseChanged = false
        private set

    private var lastCurrentMa: Int? = null
    private var dischargeStartAt: Long? = null
    private var lastUpdateAt: Long? = null

    fun update(nowMs: Long, socPercent: Int, currentMa: Int?, capacityAh: Double): Shown {
        phaseChanged = false
        if (currentMa != null) {
            val previous = lastCurrentMa
            val discharging = currentMa < -thresholdMa
            val wasDischarging = previous != null && previous < -thresholdMa
            if (previous != null && discharging != wasDischarging) {
                estimator.reset()
                phaseChanged = true
            }
            dischargeStartAt = when {
                !discharging -> null
                !wasDischarging -> nowMs
                else -> dischargeStartAt
            }
            lastCurrentMa = currentMa
            estimator.addSample(nowMs, currentMa)
        }

        val runtimeMs = estimator.remainingMs(capacityAh, socPercent)?.let(::roundToMinute)
        val current = shown
        val inWarmUp = dischargeStartAt?.let { nowMs - it < warmUpMs } == true
        val availabilityChanged = current != null && (runtimeMs == null) != (current.runtimeMs == null)
        val intervalElapsed = lastUpdateAt?.let { nowMs - it >= updateIntervalMs } ?: true
        if (current == null || availabilityChanged || inWarmUp || intervalElapsed) {
            shown = Shown(socPercent, runtimeMs)
            lastUpdateAt = nowMs
        }
        return shown!!
    }

    fun reset() {
        estimator.reset()
        shown = null
        phaseChanged = false
        lastCurrentMa = null
        dischargeStartAt = null
        lastUpdateAt = null
    }

    private fun roundToMinute(ms: Long) = ((ms + 30_000) / 60_000) * 60_000
}
