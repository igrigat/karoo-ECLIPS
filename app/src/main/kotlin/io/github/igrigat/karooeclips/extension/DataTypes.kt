package io.github.igrigat.karooeclips.extension

import android.content.Context
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import io.github.igrigat.karooeclips.R
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.UpdateNumericConfig
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Lampen-Akku in %. Daten kommen vom [EclipsDevice]; Anzeige wie Karoo-Akku. */
class SocDataType(extension: String) : DataTypeImpl(extension, TYPE_ID) {
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        emitter.onNext(UpdateNumericConfig(formatDataTypeId = DataType.Type.BATTERY_PERCENT))
    }

    companion object {
        const val TYPE_ID = "lamp-soc"
    }
}

/**
 * Licht-Restlaufzeit; Wert in Millisekunden (auf ganze Minuten gerundet), formatiert wie
 * „Zeit bis Ziel“ (Restzeit ohne Sekunden).
 */
class RuntimeDataType(extension: String) : DataTypeImpl(extension, TYPE_ID) {
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        emitter.onNext(UpdateNumericConfig(formatDataTypeId = DataType.Type.TIME_TO_DESTINATION))
    }

    companion object {
        const val TYPE_ID = "lamp-runtime"
    }
}

/** Kombinierte Kachel: Lampen-Akku in % und Restlaufzeit (h:mm) in einem Feld. */
class CombinedDataType(extension: String) : DataTypeImpl(extension, TYPE_ID) {
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        emitter.onNext(UpdateGraphicConfig(showHeader = true))
        val sizes = Sizes.from(context, config)
        if (config.preview) {
            val preview = LampReading(PREVIEW_SOC, PREVIEW_RUNTIME_MS, Trend.DISCHARGING, usbConnected = true)
            emitter.updateView(render(context, sizes, preview))
            return
        }
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        scope.launch {
            LampState.reading.collect { emitter.updateView(render(context, sizes, it)) }
        }
        emitter.setCancellable { scope.cancel() }
    }

    /**
     * Größen in Pixeln, abgeleitet von der Schriftgröße der Karoo-Zahlenfelder (`config.textSize`, in sp;
     * zweispaltig 46 sp). Auto-Size wirkt in der Karoo-Darstellung nicht, daher feste Werte.
     */
    private data class Sizes(val socPx: Float, val runtimePx: Float, val iconPx: Int) {
        companion object {
            fun from(context: Context, config: ViewConfig): Sizes {
                val basePx = config.textSize * context.resources.displayMetrics.scaledDensity
                val socPx = basePx * SOC_SCALE
                return Sizes(socPx, basePx * RUNTIME_SCALE, (socPx * ICON_SCALE).toInt())
            }
        }
    }

    private fun render(context: Context, sizes: Sizes, reading: LampReading?): RemoteViews =
        RemoteViews(context.packageName, R.layout.view_lamp_combined).apply {
            setTextViewTextSize(R.id.lamp_soc, TypedValue.COMPLEX_UNIT_PX, sizes.socPx)
            setTextViewTextSize(R.id.lamp_runtime, TypedValue.COMPLEX_UNIT_PX, sizes.runtimePx)
            if (Build.VERSION.SDK_INT >= 31) {
                for (id in intArrayOf(R.id.lamp_trend, R.id.lamp_usb)) {
                    setViewLayoutWidth(id, sizes.iconPx.toFloat(), TypedValue.COMPLEX_UNIT_PX)
                    setViewLayoutHeight(id, sizes.iconPx.toFloat(), TypedValue.COMPLEX_UNIT_PX)
                }
            }
            setTextViewText(R.id.lamp_soc, reading?.let { "${it.socPercent} %" } ?: NO_VALUE)
            setTextViewText(R.id.lamp_runtime, formatRuntime(reading?.runtimeMs))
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
        const val TYPE_ID = "lamp-combined"
        private const val NO_VALUE = "–"
        private const val PREVIEW_SOC = 66
        private const val PREVIEW_RUNTIME_MS = 9_000_000L
        private const val SOC_SCALE = 0.44f      // Akku-% relativ zur Karoo-Zahlengröße
        private const val RUNTIME_SCALE = 0.27f  // Restlaufzeit
        private const val ICON_SCALE = 0.75f     // Pfeil/USB relativ zur Akku-%-Schrift
        private const val COLOR_CHARGING = 0xFF43A047.toInt()     // grün
        private const val COLOR_DISCHARGING = 0xFFE53935.toInt()  // rot
        private const val COLOR_NEUTRAL = 0xFF9E9E9E.toInt()      // grau

        /** Millisekunden → „h:mm h“, z. B. 9 000 000 → „2:30 h“. */
        fun formatRuntime(ms: Long?): String {
            if (ms == null) return NO_VALUE
            val totalMin = ms / 60_000
            return "%d:%02d h".format(totalMin / 60, totalMin % 60)
        }
    }
}
