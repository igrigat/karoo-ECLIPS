package io.github.igrigat.karooeclips.extension

import android.os.SystemClock
import android.util.Log
import io.github.igrigat.karooeclips.Settings
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.HttpResponseState
import io.hammerhead.karooext.models.OnHttpResponse
import io.hammerhead.karooext.models.RideState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Optional: Schickt am Ende jeder Fahrt den letzten bekannten Akkustand der Lampe per HTTP POST (JSON)
 * an eine frei einstellbare Webhook-URL, z. B. einen Home-Assistant-Webhook.
 *
 * Fahrtende = Wechsel von Aufzeichnung/Pause nach Idle. Der Akkustand wird separat gemerkt, weil
 * [LampState] beim Verbindungsverlust auf null geht. Die Anfrage läuft über den Karoo (WLAN oder
 * Companion-App) mit `waitForConnection`, wird also nachgeholt, sobald wieder Netz da ist.
 */
class RideEndReporter(
    private val karooSystem: KarooSystemService,
    private val settings: Settings,
    scope: CoroutineScope,
) {
    @Volatile private var lastSoc: Int? = null
    @Volatile private var lastSocAt = 0L
    @Volatile private var riding = false
    private var consumerId: String? = null

    init {
        scope.launch {
            LampState.reading.collect { reading ->
                if (reading != null) {
                    lastSoc = reading.socPercent
                    lastSocAt = SystemClock.elapsedRealtime()
                }
            }
        }
    }

    /** Nach dem Verbinden mit dem Karoo-System aufrufen. */
    fun start() {
        if (consumerId != null) return
        consumerId = karooSystem.addConsumer<RideState> { state ->
            val nowRiding = state !is RideState.Idle
            if (riding && !nowRiding) onRideEnded()
            riding = nowRiding
        }
    }

    fun stop() {
        consumerId?.let { karooSystem.removeConsumer(it) }
        consumerId = null
    }

    private fun onRideEnded() {
        val url = settings.activeWebhookUrl
        if (url.isBlank()) return
        val soc = lastSoc
        val ageMs = SystemClock.elapsedRealtime() - lastSocAt
        if (soc == null || ageMs > MAX_AGE_MS) {
            Log.i(TAG, "Fahrtende: kein aktueller Akkustand (soc=$soc, Alter ${ageMs / 1000} s), nichts gesendet")
            return
        }
        val body = """{"soc":$soc,"age_s":${ageMs / 1000},"source":"karoo-eclips"}"""
        Log.i(TAG, "Fahrtende: sende Akkustand $soc %")
        var requestId: String? = null
        requestId = karooSystem.addConsumer(
            OnHttpResponse.MakeHttpRequest(
                method = "POST",
                url = url,
                headers = mapOf("Content-Type" to "application/json"),
                body = body.toByteArray(),
                waitForConnection = true,
            ),
            onError = { Log.w(TAG, "Webhook-Fehler: $it") },
        ) { event: OnHttpResponse ->
            val state = event.state
            if (state is HttpResponseState.Complete) {
                Log.i(TAG, "Webhook-Antwort ${state.statusCode} ${state.error ?: ""}")
                requestId?.let { karooSystem.removeConsumer(it) }
            }
        }
    }

    companion object {
        private const val TAG = "RideEndReporter"
        /** Älter als das gilt der Akkustand nicht mehr als Wert „am Fahrtende“. */
        private const val MAX_AGE_MS = 30 * 60_000L
    }
}
