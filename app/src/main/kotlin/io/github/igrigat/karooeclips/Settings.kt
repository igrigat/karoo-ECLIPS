package io.github.igrigat.karooeclips

import android.content.Context

class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Nennkapazität des Lampenakkus in Ah (Lupine 835: 3,5 Ah). */
    var capacityAh: Double
        get() = prefs.getFloat(KEY_CAPACITY, DEFAULT_CAPACITY_AH.toFloat()).toDouble()
        set(value) = prefs.edit().putFloat(KEY_CAPACITY, value.toFloat()).apply()

    /** Kopplungscode der Lampe (PIN/Passkey für BLE-Bonding), leer = nicht gesetzt. */
    var pairingCode: String
        get() = prefs.getString(KEY_PAIRING_CODE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PAIRING_CODE, value.trim()).apply()

    /**
     * Webhook am Fahrtende eingeschaltet? Standard aus. Wer vor 0.2.3 schon eine URL eingetragen hatte,
     * bleibt eingeschaltet (kein gespeicherter Schalter → an, wenn eine URL da ist).
     */
    var webhookEnabled: Boolean
        get() = if (prefs.contains(KEY_WEBHOOK_ENABLED)) prefs.getBoolean(KEY_WEBHOOK_ENABLED, false) else webhookUrl.isNotBlank()
        set(value) = prefs.edit().putBoolean(KEY_WEBHOOK_ENABLED, value).apply()

    /** Webhook-URL; bleibt gespeichert, auch wenn der Webhook ausgeschaltet ist. */
    var webhookUrl: String
        get() = prefs.getString(KEY_WEBHOOK_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_WEBHOOK_URL, value.trim()).apply()

    /** URL, an die am Fahrtende gesendet wird, oder leer, wenn der Webhook aus ist. */
    val activeWebhookUrl: String
        get() = if (webhookEnabled) webhookUrl else ""

    companion object {
        private const val KEY_WEBHOOK_URL = "webhook_url"
        private const val KEY_WEBHOOK_ENABLED = "webhook_enabled"
        private const val KEY_CAPACITY = "capacity_ah"
        private const val KEY_PAIRING_CODE = "pairing_code"
        const val DEFAULT_CAPACITY_AH = 3.5
    }
}
