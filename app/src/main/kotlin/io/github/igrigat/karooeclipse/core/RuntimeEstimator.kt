package io.github.igrigat.karooeclipse.core

import kotlin.math.abs

/**
 * Schätzt die Licht-Restlaufzeit: Kapazität_Ah × SOC / |iBat|, wobei iBat gleitend über
 * [windowMs] gemittelt wird. Liefert null, wenn kaum Strom fließt (< [minCurrentMa]) oder
 * der Akku geladen wird.
 */
class RuntimeEstimator(
    private val windowMs: Long = 60_000,
    private val minCurrentMa: Double = 50.0,
) {
    private val samples = ArrayDeque<Pair<Long, Int>>()

    fun addSample(timestampMs: Long, currentMa: Int) {
        samples.addLast(timestampMs to currentMa)
        while (samples.isNotEmpty() && samples.first().first < timestampMs - windowMs) {
            samples.removeFirst()
        }
    }

    fun averageCurrentMa(): Double? =
        if (samples.isEmpty()) null else samples.sumOf { it.second }.toDouble() / samples.size

    /** Restlaufzeit in Millisekunden oder null, wenn nicht sinnvoll berechenbar. */
    fun remainingMs(capacityAh: Double, socPercent: Int): Long? {
        val avg = averageCurrentMa() ?: return null
        // Nur Entladung (negativer Strom) mit relevanter Last zählt
        if (avg > -minCurrentMa) return null
        val remainingMah = capacityAh * 1000.0 * socPercent / 100.0
        val hours = remainingMah / abs(avg)
        return (hours * 3_600_000).toLong()
    }

    fun reset() = samples.clear()
}
