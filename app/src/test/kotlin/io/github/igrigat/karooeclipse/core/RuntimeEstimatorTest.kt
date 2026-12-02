package io.github.igrigat.karooeclipse.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuntimeEstimatorTest {
    @Test
    fun `Beispielwerte 3,5 Ah, 66 Prozent, -797 mA`() {
        val est = RuntimeEstimator()
        est.addSample(0, -797)
        // 3500 mAh * 0,66 / 797 mA = 2,898 h
        val ms = est.remainingMs(3.5, 66)!!
        assertEquals(2.898, ms / 3_600_000.0, 0.001)
    }

    @Test
    fun `Licht aus - Ruhestrom unter 50 mA ergibt keinen Wert`() {
        val est = RuntimeEstimator()
        est.addSample(0, -11)
        assertNull(est.remainingMs(3.5, 66))
    }

    @Test
    fun `Laden (positiver Strom) ergibt keinen Wert`() {
        val est = RuntimeEstimator()
        est.addSample(0, 900)
        assertNull(est.remainingMs(3.5, 66))
    }

    @Test
    fun `Mittelwert ueber 60 s, alte Werte fallen heraus`() {
        val est = RuntimeEstimator()
        est.addSample(0, -2000)
        est.addSample(30_000, -800)
        assertEquals(-1400.0, est.averageCurrentMa()!!, 0.01)
        est.addSample(61_000, -800) // Sample bei t=0 ist jetzt älter als 60 s
        assertEquals(-800.0, est.averageCurrentMa()!!, 0.01)
    }

    @Test
    fun `ohne Samples kein Wert`() {
        assertNull(RuntimeEstimator().remainingMs(3.5, 50))
    }
}
