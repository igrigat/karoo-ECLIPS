package io.github.igrigat.karooeclipse.core

/**
 * Ein geparster Statusblock der Canyon-Eclipse-Lampe ("Canyon Power Supply").
 */
data class EclipseStatus(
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
    companion object {
        private val INT = Regex("-?\\d+")

        /** Baut den Status aus den Key/Value-Paaren eines Blocks; null, wenn SOC fehlt. */
        fun fromFields(fields: Map<String, String>): EclipseStatus? {
            val soc = fields["SOC"]?.firstInt()?.takeIf { it in 0..100 } ?: return null
            return EclipseStatus(
                socPercent = soc,
                batteryCurrentMa = fields["iBat"]?.firstInt(),
                batteryVoltageMv = fields["VBat"]?.firstInt(),
                frontLightOn = fields["FL"]?.firstInt()?.let { it != 0 },
                rearLightOn = fields["RL"]?.firstInt()?.let { it != 0 },
                usbConnected = fields["USB"]?.firstInt()?.let { it != 0 },
                firmware = fields["FW"],
            )
        }

        private fun String.firstInt(): Int? = INT.find(this)?.value?.toIntOrNull()
    }
}
