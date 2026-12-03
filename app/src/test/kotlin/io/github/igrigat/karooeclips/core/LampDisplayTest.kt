package io.github.igrigat.karooeclips.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Szenarien aus dem Garagentest 03.12.2026 (3,5 Ah, 42–43 %, Block alle 5 s). */
class LampDisplayTest {
    private val cap = 3.5
    private fun minutes(ms: Long?) = ms!! / 60_000

    @Test
    fun `Licht an - hochfahrende Lampe wird in der Startphase sofort korrigiert`() {
        val d = LampDisplay()
        d.update(0, 43, -6, cap)
        assertNull(d.shown!!.runtimeMs)
        d.update(5_000, 43, -394, cap)            // Lampe fährt hoch
        assertTrue(minutes(d.shown!!.runtimeMs) > 200)
        d.update(10_000, 43, -823, cap)
        d.update(15_000, 43, -834, cap)
        // Mittel aus 3 Blöcken ≈ −684 mA → ~2:12 h; ohne Startphase stünde noch 3:49 h
        assertTrue(minutes(d.shown!!.runtimeMs) < 140)
    }

    @Test
    fun `nach der Startphase hoechstens einmal pro Minute`() {
        val d = LampDisplay()
        var t = 0L
        d.update(t, 43, -830, cap)
        repeat(13) { t += 5_000; d.update(t, 43, -830, cap) }   // 65 s, Startphase vorbei
        val before = d.shown
        t += 5_000; d.update(t, 42, -1300, cap)                   // Fernlicht, SOC sinkt
        assertEquals(before, d.shown)
        repeat(12) { t += 5_000; d.update(t, 42, -1300, cap) }
        assertEquals(42, d.shown!!.socPercent)
        assertTrue(d.shown!!.runtimeMs!! < before!!.runtimeMs!!)
    }

    @Test
    fun `Ladegeraet an - sofort Strich statt Laufzeit aus altem Mittel`() {
        val d = LampDisplay()
        var t = 0L
        repeat(20) { d.update(t, 42, -830, cap); t += 5_000 }
        assertNotNull(d.shown!!.runtimeMs)
        d.update(t, 42, 858, cap)
        assertTrue(d.phaseChanged)
        assertNull(d.shown!!.runtimeMs)
    }

    @Test
    fun `Dynamo deckt Verbrauch oder Licht aus - sofort Strich`() {
        for (current in listOf(0, -10)) {
            val d = LampDisplay()
            var t = 0L
            repeat(20) { d.update(t, 42, -830, cap); t += 5_000 }
            d.update(t, 42, current, cap)
            assertNull("bei $current mA", d.shown!!.runtimeMs)
        }
    }

    @Test
    fun `Ladegeraet ab - Laufzeit sofort aus neuer Entladung`() {
        val d = LampDisplay()
        var t = 0L
        repeat(10) { d.update(t, 42, 799, cap); t += 5_000 }
        d.update(t, 42, -818, cap)
        // 3500 mAh × 0,42 / 818 mA = 1,797 h ≈ 108 min
        assertEquals(108L, minutes(d.shown!!.runtimeMs))
    }

    @Test
    fun `Moduswechsel waehrend Entladung startet die Mittelung nicht neu`() {
        val d = LampDisplay()
        var t = 0L
        d.update(t, 42, -830, cap)
        t += 5_000; d.update(t, 42, -1300, cap)
        assertTrue(!d.phaseChanged)
    }
}
