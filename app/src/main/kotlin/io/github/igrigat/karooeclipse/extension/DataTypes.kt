package io.github.igrigat.karooeclipse.extension

import android.content.Context
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.UpdateNumericConfig
import io.hammerhead.karooext.models.ViewConfig

/** Lampen-Akku in %. Daten kommen vom [EclipseDevice]; Anzeige wie Karoo-Akku. */
class SocDataType(extension: String) : DataTypeImpl(extension, TYPE_ID) {
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        emitter.onNext(UpdateNumericConfig(formatDataTypeId = DataType.Type.BATTERY_PERCENT))
    }

    companion object {
        const val TYPE_ID = "lamp-soc"
    }
}

/** Licht-Restlaufzeit; Wert in Millisekunden, formatiert wie eine Fahrzeit (h:mm:ss). */
class RuntimeDataType(extension: String) : DataTypeImpl(extension, TYPE_ID) {
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        emitter.onNext(UpdateNumericConfig(formatDataTypeId = DataType.Type.ELAPSED_TIME))
    }

    companion object {
        const val TYPE_ID = "lamp-runtime"
    }
}
