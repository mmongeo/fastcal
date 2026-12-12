package app.fastcal.widget

import androidx.core.graphics.ColorUtils

/** Readable chip colors derived from a calendar color, for light and dark backgrounds. */
object EventColors {
    private const val DARK_TEXT = 0xFF1F1F1F.toInt()
    private const val LIGHT_TEXT = 0xFFFFFFFF.toInt()

    /** Keeps chips from glaring in dark mode. */
    fun night(color: Int): Int = ColorUtils.blendARGB(color, 0xFF131314.toInt(), 0.25f)

    fun textOn(background: Int): Int =
        if (ColorUtils.calculateLuminance(background) > 0.30) DARK_TEXT else LIGHT_TEXT
}
