package io.github.igrigat.karooeclipse.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusParserTest {
    private val block = """
        UID: cps_02
        Chg: 0, 0
        iBat: -797 mA
        VBat: 7537 mV
        SOC: 66%
        USB: 0
        FL: 1
        RL: 1
        BL: 1
        Speed: 0 km/h
        FW: 0.1.2
        Power State: 0
        Count: 1046
        TPS_COMM_Fail: 0
        EEPROM_Ver: 0006
        Paired_Conn: 1
        VAC1: 0
        VAC2: 3086
    """.trimIndent() + "\n"

    private val expected = EclipseStatus(
        socPercent = 66,
        batteryCurrentMa = -797,
        batteryVoltageMv = 7537,
        frontLightOn = true,
        rearLightOn = true,
        usbConnected = false,
        firmware = "0.1.2",
    )

    @Test
    fun `ganzer Block in einer Notification`() {
        assertEquals(listOf(expected), StatusParser().feed(block))
    }

    @Test
    fun `Block in 20-Byte-Fragmenten (MTU 23)`() {
        val parser = StatusParser()
        val results = block.encodeToByteArray().toList().chunked(20).flatMap { parser.feed(it.toByteArray()) }
        assertEquals(listOf(expected), results)
    }

    @Test
    fun `jedes einzelne Zeichen nacheinander`() {
        val parser = StatusParser()
        val results = block.flatMap { parser.feed(it.toString()) }
        assertEquals(listOf(expected), results)
    }

    @Test
    fun `Block ohne abschliessenden Zeilenumbruch`() {
        assertEquals(listOf(expected), StatusParser().feed(block.trimEnd()))
    }

    @Test
    fun `Muell davor und zwei Bloecke hintereinander`() {
        val second = block.replace("SOC: 66%", "SOC: 65%")
        val results = StatusParser().feed("xx\r\nVAC2: 1\n$block$second")
        assertEquals(listOf(66, 65), results.map { it.socPercent })
    }

    @Test
    fun `CRLF-Zeilenenden`() {
        assertEquals(listOf(expected), StatusParser().feed(block.replace("\n", "\r\n")))
    }

    @Test
    fun `Block ohne VAC2 wird vom naechsten UID abgeschlossen`() {
        val truncated = block.substringBefore("VAC1:")
        val parser = StatusParser()
        assertTrue(parser.feed(truncated).isEmpty())
        // abgeschnittener Block (abgeschlossen durch UID) + vollständiger Block
        assertEquals(listOf(66, 66), parser.feed(block).map { it.socPercent })
    }

    @Test
    fun `Block ohne SOC wird verworfen`() {
        assertTrue(StatusParser().feed(block.replace("SOC: 66%\n", "")).isEmpty())
    }
}
