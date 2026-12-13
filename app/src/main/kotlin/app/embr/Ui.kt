package app.embr

import android.content.Context
import android.graphics.Typeface

/** Ember dark palette and shared UI helpers. */
object Ui {
    const val BG_TOP = 0xFF16100D.toInt()
    const val BG_BOTTOM = 0xFF070505.toInt()
    /** The logo's flame gradient: yellow → orange → coral → pink. */
    val FLAME = intArrayOf(0xFFFFD60A.toInt(), 0xFFFF8A1F.toInt(), 0xFFFF4D4D.toInt(), 0xFFFF0F7B.toInt())
    const val GLOW_WARM = 0x2EFF8A1F
    const val GLOW_PINK = 0x1FFF0F7B
    const val PANEL = 0x26FFFFFF
    const val ACCENT = 0xFFFF6A2B.toInt()
    const val TEXT = 0xFFF5EDE8.toInt()
    const val TEXT_DIM = 0xFFA8978F.toInt()
    const val TILE_BG = 0xFF1E1714.toInt()
    const val UNFOCUSED_ALPHA = 0.72f
    const val FOCUS_SCALE = 1.1f

    private var medium: Typeface? = null
    private var bold: Typeface? = null

    fun medium(c: Context): Typeface =
        medium ?: lexend(c, 500).also { medium = it }

    fun bold(c: Context): Typeface =
        bold ?: lexend(c, 700).also { bold = it }

    /** Lexend (SIL Open Font License, see assets/fonts/OFL.txt) at [weight], from its variable font. */
    private fun lexend(c: Context, weight: Int): Typeface =
        Typeface.Builder(c.assets, "fonts/lexend.ttf").setFontVariationSettings("'wght' $weight").build()
}

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dp(v: Int): Int = dp(v.toFloat())
