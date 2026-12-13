package app.embr

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.view.animation.LinearInterpolator

/** A faint rounded border in the flame colours, with a soft light chasing round it while [start]ed. */
class SpinBorder(private val radius: Float, strokeWidth: Float, glowRadius: Float = strokeWidth * 2) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        this.strokeWidth = strokeWidth
    }
    private val rect = RectF()
    private val matrix = Matrix()
    private var angle = 0f
    private var lap = 0f
    private val spin = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 3750
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            lap = it.animatedValue as Float
            angle = (android.os.SystemClock.uptimeMillis() % 6000L) * 360f / 6000f
            invalidateSelf()
        }
    }

    /** One soft round light, drawn many times along the outline to make the trail. */
    private val dotR = strokeWidth + glowRadius * 0.8f
    private val dot: Bitmap = run {
        val size = (dotR * 2).toInt().coerceAtLeast(2)
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(b).drawCircle(size / 2f, size / 2f, size / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(size / 2f, size / 2f, size / 2f, intArrayOf(0xFFFFFFFF.toInt(), 0x66FFFFFF, 0),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        })
        b.extractAlpha().also { b.recycle() }
    }
    private val dotPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val inner = Path()
    private val measure = PathMeasure()
    private var length = 0f
    private val pos = FloatArray(2)
    private var alpha = 255

    fun start() { if (!spin.isStarted) spin.start() }
    fun stop() = spin.cancel()

    override fun onBoundsChange(b: android.graphics.Rect) {
        val inset = paint.strokeWidth / 2f
        rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
        val f = Ui.FLAME
        paint.shader = SweepGradient(rect.centerX(), rect.centerY(), intArrayOf(f[0], f[1], f[2], f[3], f[2], f[1], f[0]), null)
        path.reset(); path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        measure.setPath(path, true)
        length = measure.length
        inner.reset()
        inner.addRoundRect(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset,
            radius - inset, radius - inset, Path.Direction.CW)
    }

    override fun draw(canvas: Canvas) {
        if (length > 0f && alpha > 0) {
            canvas.save()
            canvas.clipOutPath(inner)
            val tail = length * 0.38f
            val head = lap * length
            val steps = (tail / (dotR * 0.35f)).toInt().coerceIn(12, 90)
            for (i in steps downTo 0) {
                val t = i / steps.toFloat()
                var d = (head - t * tail) % length
                if (d < 0) d += length
                measure.getPosTan(d, pos, null)
                val k = (1f - t) * minOf(1f, t / 0.06f + 0.25f)
                dotPaint.color = trail(t)
                dotPaint.alpha = (alpha * 0.45f * k).toInt()
                canvas.drawBitmap(dot, pos[0] - dotR, pos[1] - dotR, dotPaint)
            }
            canvas.restore()
        }
        matrix.setRotate(angle, rect.centerX(), rect.centerY())
        paint.shader?.setLocalMatrix(matrix)
        canvas.drawRoundRect(rect, radius, radius, paint)
    }

    /** Yellow at the head (0) through orange and coral to magenta at the tail (1). */
    private fun trail(t: Float): Int {
        val f = Ui.FLAME
        val x = (t * 3f).coerceIn(0f, 2.999f)
        val i = x.toInt()
        return mix(f[i], f[i + 1], x - i)
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) + (((b shr s) and 0xFF) - ((a shr s) and 0xFF)) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha / 4; this.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
