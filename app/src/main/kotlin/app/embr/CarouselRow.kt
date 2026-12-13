package app.embr

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/** One tile in a [CarouselRow]. */
class CarouselItem(val key: String, val label: String, var bitmap: android.graphics.Bitmap?)

/** One row of tiles (apps or posters) as a carousel. */
@SuppressLint("ViewConstructor")
class CarouselRow(
    context: Context,
    val title: String,
    private val apps: List<CarouselItem>,
    tileWdp: Int = HomeView.TILE_W,
    tileHdp: Int = HomeView.TILE_H,
    gapDp: Int = HomeView.TILE_GAP,
    /** Draws each item's label under its tile (posters). */
    private val captions: Boolean = false,
    private val onPick: (CarouselItem) -> Unit,
) : View(context) {

    private val d = resources.displayMetrics.density
    private val tileW = tileWdp * d
    private val tileH = tileHdp * d
    private val pitch = (tileWdp + gapDp) * d
    private val captionH = if (captions) 30 * d else 0f
    private val radius = 10 * d
    /** Where the focused tile sits. */
    private val anchor = ANCHOR_DP * d

    /** Target slot (unbounded when looping) and the animated position that chases it. */
    private var target = 0
    private var pos = 0f
    private var focusAmt = 0f
    private var lastFrame = 0L

    /** Tiles other than the focused one sit slightly see-through, wherever focus is on Home. */
    var dimOthers = true
        set(v) { if (field != v) { field = v; invalidate() } }

    private var pendingPkg: String? = null
    private var pendingSince = 0L

    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shaders = arrayOfNulls<Triple<BitmapShader, Int, Int>>(apps.size)
    private fun shader(i: Int): Triple<BitmapShader, Int, Int>? {
        shaders[i]?.let { return it }
        val b = apps[i].bitmap ?: return null
        return Triple(BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP), b.width, b.height).also { shaders[i] = it }
    }

    /** Call when an item's bitmap has arrived. */
    fun bitmapReady() { shaders.fill(null); invalidate() }
    private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TEXT_DIM
        textSize = 14 * d
        typeface = Ui.medium(context)
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TILE_BG }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TEXT
        textSize = 15 * d
        typeface = Ui.medium(context)
        textAlign = Paint.Align.CENTER
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
    }
    /** A soft halo behind the focused tile, in a colour taken from the tile itself. */
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glowBlur = 9 * d
    private val glowRect = RectF()
    /** One sweep per colour, centred on 0,0 and moved into place with [glowMatrix]. */
    private val sweeps = HashMap<Int, android.graphics.SweepGradient>()
    private val glowMatrix = Matrix()
    /** Where the chasing glow is round the focused tile, in degrees. */
    private var chase = 0f
    private val m = Matrix()
    private val fadeLen = FADE_DP * d
    private var edgeMask: android.graphics.LinearGradient? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w <= 0) return
        val f = (fadeLen / w).coerceAtMost(0.5f)
        val k = 0xFF000000.toInt()
        edgeMask = android.graphics.LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(0, k, k, 0),
            floatArrayOf(0f, f, 1f - f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }

    /** How visible something at [x] is, given the edge fade (for captions and plain cards). */
    private fun edgeAlpha(x: Float): Float = minOf(1f, x / fadeLen, (width - x) / fadeLen).coerceIn(0f, 1f)
    private val r = RectF()

    init {
        isFocusable = true
        isClickable = true
        isHorizontalFadingEdgeEnabled = false
        setFadingEdgeLength((FADE_DP * d).toInt())
        contentDescription = title
    }

    private val n get() = apps.size

    /** Off for rows read in order (games, soonest first), so nothing wraps in before the first. */
    var loop = true
    private val loops get() = loop && width > 0 && n * pitch > width

    private fun index(slot: Int) = ((slot % n) + n) % n

    val focusedItem: CarouselItem? get() = if (n == 0) null else apps[index(target)]

    /** Puts [key] (or the first item) under the focus spot without animating. */
    fun jumpTo(key: String?) {
        val i = apps.indexOfFirst { it.key == key }.coerceAtLeast(0)
        target = i
        pos = i.toFloat()
        invalidate()
    }

    fun setPending(pkg: String?) {
        pendingPkg = pkg?.takeIf { p -> apps.any { it.key == p } }
        pendingSince = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (tileH + 2 * PAD_V_DP * d + captionH).toInt())

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus && n > 0) leftAt = index(target)
        else if (gainFocus && alignOnEnter && n > 0 && (direction == FOCUS_DOWN || direction == FOCUS_UP)) {
            val want = leftAt.coerceIn(0, n - 1)
            target += want - index(target)
        }
        kick()
    }

    /** Glide to the same position as the row focus came from, when moving up or down into this one. */
    var alignOnEnter = false

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (n == 0) return super.onKeyDown(keyCode, event)
        val step = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return super.onKeyDown(keyCode, event)
        }
        val next = target + step
        if (loops || next in 0 until n) {
            target = next
            playSoundEffect(if (step < 0) SoundEffectConstants.NAVIGATION_LEFT else SoundEffectConstants.NAVIGATION_RIGHT)
            kick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        focusedItem?.let(onPick)
        return true
    }

    private fun kick() {
        lastFrame = 0L
        postInvalidateOnAnimation()
    }

    override fun getLeftFadingEdgeStrength() = 1f
    override fun getRightFadingEdgeStrength() = 1f

    override fun onDraw(canvas: Canvas) {
        if (n == 0) return
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame).coerceAtMost(50)) / 1000f
        lastFrame = now
        val k = 1f - exp(-dt / GLIDE_TAU)
        pos += (target - pos) * k
        if (abs(target - pos) < 0.002f) pos = target.toFloat()
        val focusGoal = if (isFocused) 1f else 0f
        focusAmt += (focusGoal - focusAmt) * (1f - exp(-dt / FOCUS_TAU))
        if (abs(focusGoal - focusAmt) < 0.01f) focusAmt = focusGoal

        val top = PAD_V_DP * d
        val first: Int
        val last: Int
        if (loops) {
            first = floor(pos - anchor / pitch).toInt() - 1
            last = first + (width / pitch).toInt() + 3
        } else {
            first = 0
            last = n - 1
        }
        val bounce = pendingBounce(now)
        for (slot in first..last) {
            val i = index(slot)
            val x = anchor + (slot - pos) * pitch
            if (x > width || x + tileW < 0) continue
            val near = (1f - abs(slot - pos)).coerceIn(0f, 1f) * focusAmt
            val s = 1f + (Ui.FOCUS_SCALE - 1f) * near
            val dim = if (dimOthers) Ui.UNFOCUSED_ALPHA + (1f - Ui.UNFOCUSED_ALPHA) * near else 1f
            val lift = if (apps[i].key == pendingPkg) bounce else 0f
            val cx = x + tileW / 2
            val cy = top + tileH / 2 - lift
            r.set(cx - tileW * s / 2, cy - tileH * s / 2, cx + tileW * s / 2, cy + tileH * s / 2)
            if (near > 0.01f) {
                val c = GlowColors.glowColor(apps[i].bitmap)
                val clear = c and 0x00FFFFFF
                val sweep = sweeps.getOrPut(c) {
                    android.graphics.SweepGradient(0f, 0f, intArrayOf(clear, clear, c, clear), floatArrayOf(0f, 0.5f, 0.92f, 1f))
                }
                glowMatrix.setRotate(chase)
                glowMatrix.postTranslate(r.centerX(), r.centerY())
                sweep.setLocalMatrix(glowMatrix)
                glow.shader = sweep
                glow.alpha = (255 * near).toInt()
                val mask = GlowMask.ring(tileW.toInt(), tileH.toInt(), radius, 5 * d, glowBlur)
                val gm = GlowMask.margin(glowBlur) * s
                glowRect.set(r.left - gm, r.top - gm, r.right + gm, r.bottom + gm)
                canvas.drawBitmap(mask, null, glowRect, glow)
            }
            drawTile(canvas, i, dim)
            if (captions) {
                captionPaint.alpha = (255 * (dim * (0.75f + 0.25f * near)) * edgeAlpha(x + tileW / 2)).toInt()
                val label = TextUtilsEllipsize(apps[i].label, tileW)
                canvas.drawText(label, x, top + tileH + tileH * (s - 1f) / 2 + 22 * d, captionPaint)
            }
            if (near > 0.01f) {
                ring.color = lighten(GlowColors.glowColor(apps[i].bitmap))
                ring.alpha = (90 * near).toInt()
                val h = ring.strokeWidth / 2
                canvas.drawRoundRect(r.left + h, r.top + h, r.right - h, r.bottom - h, radius * s, radius * s, ring)
            }
        }
        if (focusAmt > 0f) chase = (chase + dt * 120f) % 360f
        if (pos != target.toFloat() || focusAmt != focusGoal || pendingPkg != null || focusAmt > 0f) postInvalidateOnAnimation()
    }

    private fun drawTile(canvas: Canvas, i: Int, alpha: Float) {
        val a = (255 * alpha).toInt()
        val sh = shader(i)
        if (sh != null) {
            val (shader, bw, bh) = sh
            val sc = maxOf(r.width() / bw, r.height() / bh)
            m.setScale(sc, sc)
            m.postTranslate(r.centerX() - bw * sc / 2, r.centerY() - bh * sc / 2)
            shader.setLocalMatrix(m)
            tilePaint.shader = if (r.left < fadeLen || r.right > width - fadeLen) edgeMask?.let {
                android.graphics.ComposeShader(shader, it, android.graphics.PorterDuff.Mode.DST_IN)
            } ?: shader else shader
            tilePaint.alpha = a
            canvas.drawRoundRect(r, radius, radius, tilePaint)
        } else {
            bgPaint.alpha = (a * edgeAlpha(r.centerX())).toInt()
            canvas.drawRoundRect(r, radius, radius, bgPaint)
            if (captions) return
            textPaint.alpha = a
            canvas.drawText(apps[i].label, r.centerX(), r.centerY() - (textPaint.ascent() + textPaint.descent()) / 2, textPaint)
        }
    }

    private fun TextUtilsEllipsize(t: String, w: Float): String =
        android.text.TextUtils.ellipsize(t, android.text.TextPaint(captionPaint), w, android.text.TextUtils.TruncateAt.END).toString()

    /** A slow hop like the macOS Dock: rise, fall, short rest, repeat until the app opens. */
    private fun pendingBounce(now: Long): Float {
        if (pendingPkg == null) return 0f
        val t = ((now - pendingSince) % 900L) / 900f
        return if (t < 0.75f) sin(PI * t / 0.75f).toFloat() * 16 * d else 0f
    }

    companion object {
        const val ANCHOR_DP = 72
        const val FADE_DP = 64
        /** Position in the row focus last left, for [alignOnEnter]. */
        private var leftAt = 0
        const val PAD_V_DP = 14
        private const val GLIDE_TAU = 0.075f
        private const val FOCUS_TAU = 0.05f
    }

    private fun lighten(c: Int): Int = android.graphics.Color.rgb(
        (android.graphics.Color.red(c) + 255) / 2, (android.graphics.Color.green(c) + 255) / 2, (android.graphics.Color.blue(c) + 255) / 2)

    private object GlowColors {
        private val cache = java.util.WeakHashMap<android.graphics.Bitmap, Int>()

        /** The tile's main vivid colour, sampled away from its edges and ignoring near-black, near-white and grey pixels. */
        fun glowColor(b: android.graphics.Bitmap?): Int {
            if (b == null) return Ui.FLAME[1]
            cache[b]?.let { return it }
            val c = runCatching { sample(b) }.getOrNull() ?: Ui.FLAME[1]
            cache[b] = c
            return c
        }

        private fun sample(src: android.graphics.Bitmap): Int {
            val b = if (src.config == android.graphics.Bitmap.Config.HARDWARE) src.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else src
            val w = b.width; val h = b.height
            val buckets = IntArray(24); val sums = Array(24) { LongArray(3) }
            var lightN = 0
            val hsv = FloatArray(3)
            val steps = 28
            for (yi in 0 until steps) for (xi in 0 until steps) {
                val x = (w * (0.15f + 0.7f * xi / (steps - 1))).toInt().coerceIn(0, w - 1)
                val y = (h * (0.15f + 0.7f * yi / (steps - 1))).toInt().coerceIn(0, h - 1)
                val p = b.getPixel(x, y)
                if (android.graphics.Color.alpha(p) < 128) continue
                android.graphics.Color.colorToHSV(p, hsv)
                if (hsv[2] < 0.25f) continue
                if (hsv[1] < 0.3f) { if (hsv[2] > 0.6f) lightN++; continue }
                val k = (hsv[0] / 15f).toInt().coerceIn(0, 23)
                buckets[k]++
                sums[k][0] += android.graphics.Color.red(p).toLong()
                sums[k][1] += android.graphics.Color.green(p).toLong()
                sums[k][2] += android.graphics.Color.blue(p).toLong()
            }
            fun vivid(k: Int): Float {
                val n = buckets[k].coerceAtLeast(1)
                val c = android.graphics.Color.rgb((sums[k][0] / n).toInt(), (sums[k][1] / n).toInt(), (sums[k][2] / n).toInt())
                val t = FloatArray(3); android.graphics.Color.colorToHSV(c, t); return t[1] * t[2]
            }
            val best = buckets.indices.filter { buckets[it] >= 6 }.maxByOrNull { vivid(it) } ?: 0
            if (buckets[best] < 6) return if (lightN > 0) 0xFFE8E2DC.toInt() else Ui.FLAME[1]
            val n = buckets[best]
            val avg = android.graphics.Color.rgb((sums[best][0] / n).toInt(), (sums[best][1] / n).toInt(), (sums[best][2] / n).toInt())
            android.graphics.Color.colorToHSV(avg, hsv)
            hsv[1] = hsv[1].coerceAtLeast(0.85f); hsv[2] = 1f
            return android.graphics.Color.HSVToColor(hsv)
        }
    }
}
