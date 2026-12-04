package io.github.igrigat.karooeclips.core

/**
 * Ein geparster Statusblock der Canyon-ECLIPS-Lampe ("Canyon Power Supply").
 */
data class EclipsStatus(
    /** Ladezustand in %, vom Gerät berechnet. */
    val socPercent: Int,
    /** Akkustrom in mA, negativ = Entladung. */
    val batteryCurrentMa: Int?,
    /** Akkuspannung in mV. */
    val batteryVoltageMv: Int?,
    val frontLightOn: Boolean?,
    val rearLightOn: Boolean?,
    val usbConnected: Boolean?,
    val firmware: String?,
) {
    /**
     * Alle Key/Value-Paare des Blocks, für Diagnose (Felder mit noch unklarer Bedeutung).
     * Bewusst kein Konstruktor-Parameter, damit es nicht in equals/hashCode eingeht.
     */
    var raw: Map<String, String> = emptyMap()
        internal set

    /**
     * Externe Energiequelle aktiv (Nabendynamo oder Ladekabel): erster Wert von `Chg` ≠ 0
     * (`3, x` bei Dynamo/Ladegerät, sonst `0, 0`). Aus [raw] abgeleitet, null wenn das Feld fehlt.
     */
    val externalPower: Boolean?
        get() = raw["Chg"]?.firstInt()?.let { it != 0 }

    companion object {
        private val INT = Regex("-?\\d+")

        /** Baut den Status aus den Key/Value-Paaren eines Blocks; null, wenn SOC fehlt. */
        fun fromFields(fields: Map<String, String>): EclipsStatus? {
            val soc = fields["SOC"]?.firstInt()?.takeIf { it in 0..100 } ?: return null
            return EclipsStatus(
                socPercent = soc,
                batteryCurrentMa = fields["iBat"]?.firstInt(),
                batteryVoltageMv = fields["VBat"]?.firstInt(),
                frontLightOn = fields["FL"]?.firstInt()?.let { it != 0 },
                rearLightOn = fields["RL"]?.firstInt()?.let { it != 0 },
                usbConnected = fields["USB"]?.firstInt()?.let { it != 0 },
                firmware = fields["FW"],
            ).also { it.raw = fields }
        }

        private fun String.firstInt(): Int? = INT.find(this)?.value?.toIntOrNull()
    }
}
