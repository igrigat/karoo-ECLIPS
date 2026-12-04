package io.github.igrigat.karooeclips.extension

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Empfängt den Tipp auf die ECLIPS-Kachel. Der Karoo führt den PendingIntent der RemoteViews aus;
 * als Broadcast statt Activity, damit während der Fahrt kein Bildschirm aufgeht.
 * (Vorbild: Extension Karoo-KSafe, FieldTapReceiver.)
 */
class TileTapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TAP_LIGHT) return
        val extension = EclipsExtension.instance
        if (extension == null) {
            Log.w(TAG, "Kachel angetippt, aber Extension läuft nicht")
            return
        }
        extension.onTileTap()
    }

    companion object {
        private const val TAG = "EclipsExtension"
        const val ACTION_TAP_LIGHT = "io.github.igrigat.karooeclips.TAP_LIGHT"
    }
}
