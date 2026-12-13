package app.embr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** The ember simulation, shared by the overlay and HomeActivity so the hand-off between them is seamless. */
object Embers {
    class Ember {
        var x = 0f; var y = 0f; var vy = 0f; var size = 0f
        var phase = 0f; var sway = 0f; var swayHz = 0f
        var life = 0f; var maxLife = 0f; var sprite = 0; var bright = 0f
    }

    private const val COUNT = 40
    private const val FADE_IN_MS = 900f
    val embers = Array(COUNT) { Ember() }
    private var w = 0f
    private var h = 0f
    private var density = 1f
    private var lastStep = 0L
    private var startAt = 0L
    var running = false
        private set
    lateinit var sprites: List<Bitmap>

    fun setup(c: Context, width: Int, height: Int) {
        if (w > 0f || width == 0) return
        density = c.resources.displayMetrics.density
        w = width.toFloat(); h = height.toFloat()
        sprites = Ui.FLAME.map { sprite(it) }
        embers.forEach { spawn(it, initial = true) }
    }

    /** Starts (or keeps) the embers going; they fade in when starting. */
    fun begin() {
        if (running) return
        running = true
        startAt = SystemClock.uptimeMillis()
        lastStep = 0L
    }

    /** Stops the embers until the next [begin]. */
    fun pause() {
        running = false
    }

    /** 0..1 fade for the whole layer. */
    fun opacity(now: Long) = if (!running) 0f else ((now - startAt) / FADE_IN_MS).coerceIn(0f, 1f)

    /** Advances to [now]; safe to call from several views in one frame. */
    fun step(now: Long) {
        if (!running || w == 0f) return
        val dt = if (lastStep == 0L) 0f else ((now - lastStep).coerceAtMost(100)) / 1000f
        lastStep = now
        if (dt == 0f) return
        val t = now / 1000f
        for (e in embers) {
            e.life += dt
            e.y -= e.vy * dt
            e.vy += 4f * density * dt
            e.x += sin(2f * PI.toFloat() * e.swayHz * t + e.phase) * e.sway * dt +
                sin(0.37f * t + e.phase * 2f) * 6f * density * dt
            if (e.life > e.maxLife || e.y < -e.size) spawn(e, initial = false)
        }
    }

    private fun spawn(e: Ember, initial: Boolean) {
        e.size = (5 + Random.nextFloat() * Random.nextFloat() * 16) * density
        e.x = Random.nextFloat() * w
        e.y = if (initial) Random.nextFloat() * h else h + e.size
        e.vy = (14 + Random.nextFloat() * 30) * density
        e.sway = (6 + Random.nextFloat() * 22) * density
        e.swayHz = 0.08f + Random.nextFloat() * 0.25f
        e.phase = Random.nextFloat() * 2f * PI.toFloat()
        e.maxLife = 9f + Random.nextFloat() * 12f
        e.life = if (initial) Random.nextFloat() * e.maxLife * 0.6f else 0f
        e.sprite = Random.nextInt(Ui.FLAME.size)
        e.bright = 0.55f + Random.nextFloat() * 0.45f
    }

    /** A diffused glow in one flame colour. */
    private fun sprite(color: Int): Bitmap {
        val s = 64
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        fun col(a: Int) = Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(s / 2f, s / 2f, s / 2f, intArrayOf(col(200), col(110), col(30), 0),
                floatArrayOf(0f, 0.3f, 0.65f, 1f), Shader.TileMode.CLAMP)
        }
        Canvas(bmp).drawCircle(s / 2f, s / 2f, s / 2f, p)
        return bmp
    }
}

/** Draws [Embers] as soft glows. */
class EmberView(context: Context) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val dst = RectF()
    private var visible = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = Embers.setup(context, w, h)

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        if (isVisible) postInvalidateOnAnimation()
    }

    /** Call after [Embers.begin] so this view starts drawing. */
    fun kick() = postInvalidateOnAnimation()

    override fun onDraw(canvas: Canvas) {
        if (!Embers.running) return
        val now = SystemClock.uptimeMillis()
        Embers.step(now)
        val layer = Embers.opacity(now)
        for (e in Embers.embers) {
            val p = e.life / e.maxLife
            val fade = when {
                p < 0.15f -> p / 0.15f
                p > 0.7f -> (1f - p) / 0.3f
                else -> 1f
            }
            val flicker = 0.8f + 0.2f * sin(e.life * 7f + e.phase)
            paint.alpha = (255 * e.bright * fade * flicker * 0.5f * layer).toInt().coerceIn(0, 255)
            val r = e.size / 2f * 2.6f
            dst.set(e.x - r, e.y - r, e.x + r, e.y + r)
            canvas.drawBitmap(Embers.sprites[e.sprite], null, dst, paint)
        }
        if (visible) postInvalidateDelayed(30)
    }
}

/** Frosted glass over the whole background: a faint even lift over the embers. */
class FrostView(context: Context) : View(context) {
    override fun onDraw(canvas: Canvas) = canvas.drawColor(0x14FFFFFF)
}
