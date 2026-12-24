package io.github.igrigat.karooeclips.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** Szenarien aus der Probefahrt 04.12.2026 und den Garagentests 03.12.2026. */
class LightDetectorTest {
    private var now = 0L
    private fun LightDetector.feed(current: Int?, ext: Boolean = false, usb: Boolean = false, fl: Boolean? = true, rl: Boolean? = true): LightState {
        now += 5_000
        return update(now, current, ext, usb, fl, rl)
    }

    @Test
    fun `Halt mit Abblendlicht - an`() {
        assertEquals(LightState.ON, LightDetector().feed(-824))
    }

    @Test
    fun `Licht per Taste aus - FL bleibt 1, Ruhestrom heisst aus`() {
        val d = LightDetector()
        d.feed(-824)
        assertEquals(LightState.OFF, d.feed(-26))
    }

    @Test
    fun `Dynamo liefert - Zustand bleibt, vorher unbekannt bleibt unbekannt`() {
        val d = LightDetector()
        assertEquals(LightState.UNKNOWN, d.feed(900, ext = true))
        d.feed(-830)
        assertEquals(LightState.ON, d.feed(950, ext = true))
        assertEquals(LightState.ON, d.feed(0, ext = true))
    }

    @Test
    fun `Strom positiv ohne Chg-Meldung - nicht als aus werten`() {
        val d = LightDetector()
        d.feed(-830)
        assertEquals(LightState.ON, d.feed(241, ext = false))
    }

    @Test
    fun `USB-Verbraucher allein ist kein Licht`() {
        val d = LightDetector()
        assertEquals(LightState.OFF, d.feed(-200, usb = true))
        assertEquals(LightState.ON, d.feed(-520, usb = true))
    }

    @Test
    fun `FL und RL beide 0 - aus, auch waehrend der Fahrt`() {
        val d = LightDetector()
        d.feed(-830)
        assertEquals(LightState.OFF, d.feed(900, ext = true, fl = false, rl = false))
    }

    @Test
    fun `Schaltbefehl waehrend der Fahrt gilt, bis die Messung widerspricht`() {
        val d = LightDetector()
        d.feed(-830)
        d.commanded(now, on = false)
        assertEquals(LightState.OFF, d.feed(1200, ext = true))
        assertEquals(LightState.ON, d.feed(-830))     // Dynamo steht, Licht brennt doch
    }

    @Test
    fun `nach Einschaltbefehl kein Flackern, solange die Lampe hochfaehrt`() {
        val d = LightDetector()
        d.feed(-8, fl = false, rl = false)
        d.commanded(now, on = true)
        now += 300
        assertEquals(LightState.ON, d.update(now, -7, false, false, true, false))  // erster Block: noch kein Strom
        assertEquals(LightState.ON, d.feed(-400))
    }

    @Test
    fun `Aufwachen per Dynamo nach Sperre - sofort an, obwohl Dynamo laedt`() {
        val d = LightDetector()
        assertEquals(LightState.OFF, d.feed(-6, fl = false, rl = false))
        assertEquals(LightState.ON, d.feed(39, ext = true, fl = true, rl = true))
        assertEquals(LightState.ON, d.feed(0, ext = true))
    }

    @Test
    fun `schnell an und wieder aus - verspaeteter Block schaltet nicht zurueck auf an`() {
        val d = LightDetector()
        d.feed(-7, fl = false, rl = false)
        d.commanded(now, on = true)
        now += 1_000
        d.commanded(now, on = false)
        now += 200
        assertEquals(LightState.OFF, d.update(now, -7, false, false, true, true))   // Antwort auf den ersten Tipp
        now += 200
        assertEquals(LightState.OFF, d.update(now, -7, false, false, false, false))
        now += 1_000
        assertEquals(LightState.ON, d.update(now, 39, true, false, true, true))     // Dynamo weckt die Lampe wirklich
    }

    @Test
    fun `Haltezeit vorbei - Messung zaehlt wieder`() {
        val d = LightDetector()
        d.commanded(now, on = true)
        d.feed(-8)
        assertEquals(LightState.OFF, d.feed(-8))
    }
}
