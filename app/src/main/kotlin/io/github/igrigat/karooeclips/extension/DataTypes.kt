package io.github.igrigat.karooeclips.extension

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import io.github.igrigat.karooeclips.R
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil

/**
 * Das einzige Datenfeld der Extension („ECLIPS“): ein Wert in Karoo-Zahlengröße – Restlaufzeit (h:mm)
 * beim Entladen, sonst Akku-% – dazu Lade-/Entlade-Pfeil und USB-Symbol.
 */
class CombinedDataType(extension: String) : DataTypeImpl(extension, TYPE_ID) {
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        emitter.onNext(UpdateGraphicConfig(showHeader = true))
        val sizes = Sizes.from(context, config)
        if (config.preview) {
            val preview = LampReading(
                PREVIEW_SOC, PREVIEW_RUNTIME_MS, Trend.DISCHARGING, usbConnected = true,
            )
            emitter.updateView(render(context, sizes, preview))
            return
        }
        // Tipp auf die Kachel schaltet das Licht (TileTapReceiver → EclipsExtension.onTileTap).
        val tap = PendingIntent.getBroadcast(
            context,
            TAP_REQUEST_CODE,
            Intent(TileTapReceiver.ACTION_TAP_LIGHT).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        scope.launch {
            LampState.reading.collect {
                val views = render(context, sizes, it)
                views.setOnClickPendingIntent(R.id.lamp_root, tap)
                emitter.updateView(views)
                // Der Karoo verwirft Updates, die < 900 ms nach dem letzten kommen. Solange warten: Der
                // StateFlow hält nur den neuesten Wert, der danach sicher gezeichnet wird.
                delay(MIN_UPDATE_INTERVAL_MS)
            }
        }
        emitter.setCancellable { scope.cancel() }
    }

    /**
     * Größen in Pixeln. Die Schrift entspricht der Karoo-Zahlenschrift (`config.textSize`, in sp;
     * zweispaltig 46 sp) und wird nur verkleinert, wenn der Text sonst nicht in die Kachel passt.
     * Auto-Size wirkt in der Karoo-Darstellung nicht, daher berechnete Werte.
     */
    private class Sizes(
        val basePx: Float, val iconPx: Int, val textWidthPx: Float, val color: Int, val densityDpi: Int,
    ) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.color = color
            it.textAlign = Paint.Align.RIGHT
        }

        /**
         * Wert als Bild, so hoch wie die Ziffern selbst. Eine TextView-Zeile ist mit dem Leerraum der
         * Schrift höher als der Platz unter dem Kacheltitel, die Ziffern wurden unten abgeschnitten.
         * Die Bildgröße hängt nicht vom Text ab, damit alle Werte auf derselben Grundlinie stehen.
         */
        fun valueBitmap(text: String): Bitmap {
            paint.textSize = basePx
            val glyphs = Rect().also { paint.getTextBounds(GLYPHS, 0, GLYPHS.length, it) }
            val bitmap = Bitmap.createBitmap(
                ceil(textWidthPx).toInt().coerceAtLeast(1),
                glyphs.height().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            bitmap.density = densityDpi
            val width = paint.measureText(text)
            if (width > textWidthPx) paint.textSize = basePx * textWidthPx / width
            Canvas(bitmap).drawText(text, bitmap.width.toFloat(), -glyphs.top.toFloat(), paint)
            return bitmap
        }

        companion object {
            fun from(context: Context, config: ViewConfig): Sizes {
                val metrics = context.resources.displayMetrics
                val basePx = config.textSize * metrics.scaledDensity
                val iconPx = (basePx * ICON_SCALE).toInt()
                // Kachelbreite minus Rand (2 × 4 dp), Symbolspalte und deren Abstand (4 dp).
                val textWidthPx = config.viewSize.first - 12 * metrics.density - iconPx
                return Sizes(basePx, iconPx, textWidthPx, context.getColor(R.color.lamp_text), metrics.densityDpi)
            }
        }
    }

    private fun render(context: Context, sizes: Sizes, reading: LampReading?): RemoteViews =
        RemoteViews(context.packageName, R.layout.view_lamp_combined).apply {
            val text = displayText(reading)
            setImageViewBitmap(R.id.lamp_value, sizes.valueBitmap(text))
            setContentDescription(R.id.lamp_value, text)
            if (Build.VERSION.SDK_INT >= 31) {
                for (id in intArrayOf(R.id.lamp_trend, R.id.lamp_usb)) {
                    setViewLayoutWidth(id, sizes.iconPx.toFloat(), TypedValue.COMPLEX_UNIT_PX)
                    setViewLayoutHeight(id, sizes.iconPx.toFloat(), TypedValue.COMPLEX_UNIT_PX)
                }
            }
            // Unsichtbar statt GONE, damit Pfeil und USB-Symbol immer gleich groß und an ihrem Platz bleiben.
            setViewVisibility(R.id.lamp_usb, if (reading?.usbConnected == true) View.VISIBLE else View.INVISIBLE)
            val trend = when (reading?.trend) {
                Trend.CHARGING -> R.drawable.ic_trend_up to COLOR_CHARGING
                Trend.DISCHARGING -> R.drawable.ic_trend_down to COLOR_DISCHARGING
                Trend.BALANCED -> R.drawable.ic_trend_flat to COLOR_NEUTRAL
                else -> null
            }
            if (trend == null) {
                setViewVisibility(R.id.lamp_trend, View.INVISIBLE)
            } else {
                setImageViewResource(R.id.lamp_trend, trend.first)
                setInt(R.id.lamp_trend, "setColorFilter", trend.second)
                setViewVisibility(R.id.lamp_trend, View.VISIBLE)
            }
        }

    companion object {
        /** Etwas über der 900-ms-Sperre von ViewEmitter.updateView (karoo-ext 1.1.10). */
        private const val MIN_UPDATE_INTERVAL_MS = 1_000L
        const val TYPE_ID = "lamp-combined"
        private const val TAP_REQUEST_CODE = 1
        private const val GLYPHS = "0123456789:%"  // bestimmt die Bildhöhe des Werts
        private const val NO_VALUE = "–"
        private const val PREVIEW_SOC = 66
        private const val PREVIEW_RUNTIME_MS = 9_000_000L
        private const val ICON_SCALE = 0.4f      // Pfeil/USB relativ zur Karoo-Zahlengröße (zwei übereinander)
        private const val COLOR_CHARGING = 0xFF43A047.toInt()     // grün
        private const val COLOR_DISCHARGING = 0xFFE53935.toInt()  // rot
        private const val COLOR_NEUTRAL = 0xFF9E9E9E.toInt()      // grau

        /**
         * Genau ein Wert: Restlaufzeit, solange der Akku entladen wird (es gibt eine Laufzeit),
         * sonst Akku-% (Laden, Dynamo deckt den Verbrauch, Licht aus); ohne Verbindung „–“.
         */
        fun displayText(reading: LampReading?): String = when {
            reading == null -> NO_VALUE
            reading.runtimeMs != null -> formatRuntime(reading.runtimeMs)
            else -> "${reading.socPercent}%"
        }

        /** Millisekunden → „h:mm“, z. B. 9 000 000 → „2:30“. */
        fun formatRuntime(ms: Long): String {
            val totalMin = ms / 60_000
            return "%d:%02d".format(totalMin / 60, totalMin % 60)
        }
    }
}
