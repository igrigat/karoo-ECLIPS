package io.github.igrigat.karooeclipse.core

/**
 * Fragmenttoleranter Parser für die ASCII-Statusblöcke vom NUS-TX-Kanal.
 *
 * Ein Block beginnt mit `UID:` und endet mit der Zeile `VAC2:`. Notifications können
 * einen Block (bei kleiner MTU) zerstückeln oder mehrere Blöcke enthalten. Ein Block gilt als
 * vollständig, sobald `VAC2:` beginnt (alle benötigten Felder stehen davor) oder der
 * nächste `UID:` kommt.
 */
class StatusParser {
    private val buffer = StringBuilder()

    /** Hängt Rohdaten an und liefert alle dadurch vollständig gewordenen Blöcke. */
    fun feed(bytes: ByteArray): List<EclipseStatus> = feed(bytes.decodeToString())

    fun feed(text: String): List<EclipseStatus> {
        buffer.append(text)
        val result = mutableListOf<EclipseStatus>()
        while (true) {
            val start = buffer.indexOf(START)
            if (start < 0) {
                // Kein Blockanfang in Sicht: Müll verwerfen, aber ein evtl. angeschnittenes "UID" behalten
                if (buffer.length > START.length) buffer.delete(0, buffer.length - START.length)
                break
            }
            if (start > 0) buffer.delete(0, start)

            val end = blockEnd() ?: break
            parseBlock(buffer.substring(0, end))?.let(result::add)
            buffer.delete(0, end)
        }
        if (buffer.length > MAX_BUFFER) buffer.setLength(0)
        return result
    }

    fun reset() = buffer.setLength(0)

    /** Ende des Blocks am Pufferanfang, oder null wenn noch unvollständig. */
    private fun blockEnd(): Int? {
        val vac2 = buffer.indexOf(END_KEY, START.length)
        val nextStart = buffer.indexOf(START, START.length)
        return when {
            vac2 >= 0 && (nextStart < 0 || vac2 < nextStart) -> vac2 + END_KEY.length
            nextStart >= 0 -> nextStart
            else -> null
        }
    }

    private fun parseBlock(block: String): EclipseStatus? {
        val fields = block.lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            .toMap()
        return EclipseStatus.fromFields(fields)
    }

    private companion object {
        const val START = "UID:"
        const val END_KEY = "VAC2:"
        const val MAX_BUFFER = 4096
    }
}
