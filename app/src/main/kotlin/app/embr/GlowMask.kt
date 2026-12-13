package app.embr

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint

/** A blurred rounded-rect outline, drawn once in software and kept as an alpha mask. */
object GlowMask {
    private val cache = HashMap<String, Bitmap>()

    /** The margin the mask has on every side, beyond the rect it outlines. */
    fun margin(blur: Float) = (blur * 2.5f).toInt() + 2

    fun ring(w: Int, h: Int, radius: Float, stroke: Float, blur: Float): Bitmap {
        val key = "$w:$h:$radius:$stroke:$blur"
        cache[key]?.let { return it }
        val m = margin(blur)
        val src = Bitmap.createBitmap(w + 2 * m, h + 2 * m, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = 0xFFFFFFFF.toInt()
            maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        val c = Canvas(src)
        c.drawRoundRect(m.toFloat(), m.toFloat(), (m + w).toFloat(), (m + h).toFloat(), radius, radius, p)
        val inset = stroke / 2
        c.drawRoundRect(m + inset, m + inset, m + w - inset, m + h - inset, radius - inset, radius - inset,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR) })
        val mask = src.extractAlpha()
        src.recycle()
        cache[key] = mask
        return mask
    }
}
