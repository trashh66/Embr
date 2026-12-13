package app.embr.watch

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.anyware.core.model.MediaType
import app.anyware.core.model.Offer
import app.anyware.core.model.TitleRef
import app.anyware.core.services.ServiceRegistry
import app.anyware.vpn.VpnState
import app.embr.Apps
import app.embr.R
import app.embr.SpinBorder
import app.embr.Ui
import app.embr.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** A full-screen layer over Home (search, a title, the launch sequence...). */
abstract class Page(context: Context, val key: String) : FrameLayout(context) {
    /** Set by HomeView. */
    var nav: Nav? = null
    open fun focusFirst() { focusSearch(null, FOCUS_DOWN) ?: requestFocus() }
    /** Called when anything in [Watch] changed. */
    open fun refresh() {}
    open fun onClosed() {}
    /** True when the page used Back itself. */
    open fun onBack(): Boolean = false
}

/** What pages can ask Home to do. */
interface Nav {
    fun push(p: Page)
    fun pop()
}

internal fun Context.text(s: CharSequence, sp: Float, color: Int = Ui.TEXT, bold: Boolean = false) = TextView(this).apply {
    text = s
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    typeface = if (bold) Ui.bold(this@text) else Ui.medium(this@text)
}

fun flag(cc: String): String =
    if (cc.length != 2 || !cc.all { it in 'A'..'Z' }) "" else cc.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

fun countryName(cc: String): String = java.util.Locale("", cc).displayCountry.ifBlank { cc }

internal class Rounded(private val r: Float) : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, r)
}

private fun Context.ring(radiusDp: Float) = GradientDrawable().apply {
    cornerRadius = dp(radiusDp).toFloat()
    setStroke(dp(3), Color.WHITE)
    setColor(0)
    alpha = 0
}

/** Scale + white outline on focus, embr's focus style. */
internal fun View.focusStyle(scale: Float, radiusDp: Float, target: View = this) {
    target.foreground = context.ring(radiusDp)
    onFocusChangeListener = View.OnFocusChangeListener { _, has ->
        target.foreground?.alpha = if (has) 255 else 0
        val s = if (has) scale else 1f
        animate().scaleX(s).scaleY(s).setDuration(110).start()
        translationZ = if (has) context.dp(4).toFloat() else 0f
    }
}

internal fun Context.pageBackground() = GradientDrawable(
    GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFA110C0A.toInt(), 0xFF070505.toInt()),
)

/** A focusable row of the side-panel style (title + subtitle). */
internal fun LinearLayout.panelRow(title: String, subtitle: String?, selected: Boolean = false, onClick: (() -> Unit)?): LinearLayout {
    val c = context
    val bg = GradientDrawable().apply { cornerRadius = c.dp(14).toFloat(); setColor(0x1FFFFFFF); alpha = if (selected) 120 else 0 }
    val t = c.text(title, 19f, if (selected) Ui.TEXT else Ui.TEXT_DIM)
    val r = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        isFocusable = true
        isClickable = onClick != null
        setPadding(c.dp(16), c.dp(11), c.dp(16), c.dp(11))
        background = bg
        addView(t)
        if (subtitle != null) addView(c.text(subtitle, 14f, Ui.TEXT_DIM).apply { alpha = 0.8f })
        setOnFocusChangeListener { _, has ->
            bg.alpha = if (has) 255 else if (selected) 120 else 0
            t.setTextColor(if (has || selected) Ui.TEXT else Ui.TEXT_DIM)
        }
        onClick?.let { c2 -> setOnClickListener { c2() } }
    }
    addView(r, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(6) })
    return r
}

@SuppressLint("ViewConstructor")
class SearchPage(context: Context) : Page(context, "search") {
    private val field: EditText
    private var lastKeyAt = 0L

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN) lastKeyAt = event.eventTime
        return super.dispatchKeyEvent(event)
    }
    private val status: TextView
    private val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
    private val main = Handler(Looper.getMainLooper())
    private var shown: List<TitleRef>? = null
    private var shownSports: List<SportsMatch>? = null
    private lateinit var scroll: android.widget.ScrollView
    private val debounce = Runnable { Watch.search(field.text.toString()) }

    init {
        background = context.pageBackground()
        val c = context
        field = EditText(c).apply {
            id = generateViewId()
            hint = c.getString(R.string.search_hint)
            setHintTextColor(Ui.TEXT_DIM)
            setTextColor(Ui.TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Ui.medium(c)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = c.dp(12)
            setPadding(c.dp(20), c.dp(12), c.dp(20), c.dp(12))
            background = GradientDrawable().apply { cornerRadius = c.dp(26).toFloat(); setColor(Ui.PANEL) }
            val spin = SpinBorder(c.dp(26).toFloat(), c.dp(3).toFloat()).apply { alpha = 0 }
            foreground = spin
            setText(Watch.query)
            setOnFocusChangeListener { _, has ->
                spin.alpha = if (has) 255 else 0; if (has) spin.start() else spin.stop()
                if (!has && android.os.SystemClock.uptimeMillis() - lastKeyAt > 400) post { if (isAttachedToWindow) requestFocus() }
            }
            viewTreeObserver.addOnWindowFocusChangeListener { win ->
                if (win && hasFocus()) { spin.alpha = 255; spin.start(); invalidate() }
            }
            setOnEditorActionListener { _, _, _ -> main.removeCallbacks(debounce); Watch.search(text.toString()); false }
            setOnKeyListener { _, code, e ->
                if (code == KeyEvent.KEYCODE_DPAD_DOWN && e.action == KeyEvent.ACTION_DOWN && nextFocusDownId != View.NO_ID) {
                    this@SearchPage.findViewById<View>(nextFocusDownId)?.requestFocus() ?: false
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) { main.removeCallbacks(debounce); main.postDelayed(debounce, 600) }
            })
        }
        status = c.text("", 16f, Ui.TEXT_DIM)
        val top = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(c.dp(48), c.dp(28), c.dp(48), c.dp(8))
            clipChildren = false
            clipToPadding = false
            addView(field, LinearLayout.LayoutParams(c.dp(560), -2))
            addView(status, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = c.dp(24) })
        }
        scroll = app.embr.FadeScroll(c).apply {
            setOnFocusChangeListener { _, has -> if (has) post { field.requestFocus() } }
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setPadding(0, c.dp(8), 0, c.dp(40))
            addView(grid)
        }
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(top)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }, LayoutParams(-1, -1))
        refresh()
    }

    override fun focusFirst() {
        field.requestFocus()
        if (field.text.isEmpty()) field.postDelayed({
            if (field.hasFocus()) context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.showSoftInput(field, 0)
        }, 150)
    }

    override fun onClosed() { main.removeCallbacks(debounce) }

    override fun refresh() {
        status.text = when {
            Watch.searchBusy -> "Searching…"
            Watch.searchError != null && Watch.sports.isEmpty() -> Watch.searchError
            Watch.results.isEmpty() && Watch.sports.isEmpty() -> "Find any movie, show or game. embr finds where it streams, at home or through the VPN."
            else -> ""
        }
        if (shown === Watch.results && shownSports === Watch.sports) return
        shown = Watch.results
        shownSports = Watch.sports
        val keepField = field.hasFocus() || findFocus() == null || findFocus() === scroll
        grid.removeAllViews()
        val c = context
        val rows = listOf(
            "Shows" to Watch.results.filter { it.type == MediaType.TV },
            "Movies" to Watch.results.filter { it.type == MediaType.MOVIE },
        ).filter { it.second.isNotEmpty() }
        var prevId = field.id
        val games = Watch.sports
        if (games.isNotEmpty()) {
            grid.addView(c.text(games.first().league.ifEmpty { "Sport" }.let { if (games.any { it.live }) "$it  ·  Live and upcoming" else "$it  ·  Upcoming" }, 17f, Ui.TEXT_DIM).apply {
                setPadding(c.dp(app.embr.CarouselRow.ANCHOR_DP + 2), c.dp(10), 0, 0)
            })
            val twelve = app.embr.HomePrefs.clock == 1
            val items = games.map { g -> app.embr.CarouselItem("game:${g.id}", Sports.whenLabel(g, twelve), MatchTile.render(c, g, null, null)) }
            val row = app.embr.CarouselRow(c, "Games", items, MatchTile.W_DP, MatchTile.H_DP, 22, captions = true) { item ->
                games.firstOrNull { "game:${it.id}" == item.key }?.let { Watch.match = it; nav?.push(SportsPage(c)) }
            }.apply {
                id = generateViewId()
                loop = false
                nextFocusUpId = prevId
                dimOthers = true
                alignOnEnter = true
            }
            games.forEachIndexed { i, g -> MatchTile.load(c, g) { bmp -> items[i].bitmap = bmp; row.bitmapReady() } }
            field.nextFocusDownId = row.id
            prevId = row.id
            grid.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        for ((label, titles) in rows) {
            grid.addView(c.text(label, 17f, Ui.TEXT_DIM).apply {
                setPadding(c.dp(app.embr.CarouselRow.ANCHOR_DP + 2), c.dp(10), 0, 0)
            })
            val byKey = titles.associateBy { "${it.type}:${it.tmdbId}" }
            val items = titles.map { t -> app.embr.CarouselItem("${t.type}:${t.tmdbId}", t.name + (t.year?.let { "  ·  $it" } ?: ""), null) }
            val row = app.embr.CarouselRow(c, label, items, POSTER_W, POSTER_H, 22, captions = true) { item ->
                byKey[item.key]?.let { Watch.openDetail(it); nav?.push(DetailPage(c)) }
            }.apply {
                id = generateViewId()
                nextFocusUpId = prevId
                dimOthers = true
                alignOnEnter = true
            }
            items.forEachIndexed { i, item -> Images.get(titles[i].posterUrl(185)) { bmp -> item.bitmap = bmp; row.bitmapReady() } }
            if (prevId == field.id) field.nextFocusDownId = row.id
            prevId = row.id
            grid.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        scroll.scrollTo(0, 0)
        if (keepField) field.requestFocus()
        else grid.getChildAt(1)?.requestFocus()
    }

    companion object {
        const val POSTER_W = 128
        const val POSTER_H = 192
    }
}

@SuppressLint("ViewConstructor")
class DetailPage(context: Context) : Page(context, "detail") {
    private val backdrop = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val title = context.text("", 44f, bold = true).apply { letterSpacing = -0.02f }
    private val meta = context.text("", 16f, Ui.TEXT_DIM)
    private val overview = context.text("", 16f, Ui.TEXT_DIM).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.15f) }
    private val sections = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private var shown: Detail? = null

    init {
        val c = context
        setBackgroundColor(0xFF0B0807.toInt())
        addView(backdrop, LayoutParams(-1, -1))
        addView(View(c).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF20B0807.toInt(), 0xB30B0807.toInt(), 0x330B0807))
        }, LayoutParams(-1, -1))
        addView(View(c).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xF20B0807.toInt(), 0x000B0807))
        }, LayoutParams(-1, c.dp(260), Gravity.BOTTOM))
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(c.dp(64), c.dp(52), c.dp(48), c.dp(40))
            addView(title)
            addView(meta, LinearLayout.LayoutParams(-2, -2).apply { topMargin = c.dp(4) })
            addView(overview, LinearLayout.LayoutParams(c.dp(620), -2).apply { topMargin = c.dp(14) })
            addView(sections, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(18) })
        }
        addView(ScrollView(c).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            addView(col)
        }, LayoutParams(-1, -1))
        refresh()
    }

    override fun focusFirst() {
        sections.findFocus() ?: firstCard()?.requestFocus() ?: requestFocus()
    }

    private fun firstCard(): View? {
        for (i in 0 until sections.childCount) {
            val hs = sections.getChildAt(i) as? HorizontalScrollView ?: continue
            return (hs.getChildAt(0) as LinearLayout).getChildAt(0)
        }
        return null
    }

    override fun onBack(): Boolean { Watch.closeDetail(); return false }

    override fun refresh() {
        val d = Watch.detail ?: return
        if (d === shown) return
        val firstShow = shown?.title != d.title
        shown = d
        val t = d.title
        if (firstShow) {
            title.text = t.name
            meta.text = listOfNotNull(t.year, if (t.type == MediaType.TV) "Series" else "Movie").joinToString("  ·  ")
            overview.text = t.overview ?: ""
            Images.load(t.backdropUrl(780), backdrop)
        }
        val hadFocus = sections.hasFocus()
        sections.removeAllViews()
        val g = d.groups
        when {
            d.loading -> sections.addView(context.text("Finding where it streams…", 18f, Ui.TEXT_DIM))
            d.error != null -> sections.addView(context.text(d.error, 18f, 0xFFFF6B6B.toInt()))
            g == null || g.isEmpty && g.missingConfig.isEmpty() -> sections.addView(context.text("Not streaming anywhere we can reach right now.", 18f, Ui.TEXT_DIM))
            else -> {
                if (g.watchNow.isNotEmpty()) section("Watch now", g.watchNow.map { it to "Here" })
                if (g.viaVpn.isNotEmpty()) section("Watch through the VPN", g.viaVpn.map { it.best.offer to "${flag(it.best.offer.country)}  ${countryName(it.best.offer.country)}" })
                if (g.rentBuy.isNotEmpty()) section("Rent or buy", g.rentBuy.map { it to (if (it.type.name == "RENT") "Rent" else "Buy") })
                if (g.getApp.isNotEmpty()) section("Get the app", g.getApp.map { it to "Install" })
                if (g.missingConfig.isNotEmpty() && g.watchNow.isEmpty() && g.viaVpn.isEmpty()) sections.addView(context.text(
                    "It's on " + g.missingConfig.take(3).joinToString(", ") { "${it.providerName} in ${flag(it.country)} ${countryName(it.country)}" } +
                        ", but you'll need a VPN configuration file for " + (if (g.missingConfig.map { it.country }.distinct().size > 1) "one of those countries" else "that country") +
                        " to watch it. Add one in Settings › VPN › VPN configuration.",
                    16f, Ui.TEXT_DIM,
                ).apply { setPadding(0, context.dp(10), context.dp(40), 0); setLineSpacing(0f, 1.25f) })
            }
        }
        if (hadFocus || !firstShow) focusFirst()
    }

    private fun section(label: String, offers: List<Pair<Offer, String>>) {
        val c = context
        sections.addView(c.text(label, 17f, Ui.TEXT_DIM).apply { setPadding(0, c.dp(12), 0, c.dp(2)) })
        val line = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        for ((o, caption) in offers) line.addView(card(o, caption), LinearLayout.LayoutParams(c.dp(150), -2).apply { marginEnd = c.dp(16) })
        sections.addView(HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setPadding(0, c.dp(8), c.dp(48), c.dp(4))
            addView(line)
        })
    }

    private fun card(o: Offer, caption: String): View {
        val c = context
        val pkg = o.serviceId?.let { Watch.installed[it] }
        val tile: Bitmap? = pkg?.let { Apps.tile(it) }
        val box = FrameLayout(c).apply {
            clipToOutline = true
            outlineProvider = Rounded(c.dp(10).toFloat())
            setBackgroundColor(Ui.TILE_BG)
            if (tile != null) addView(ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(tile) }, LayoutParams(-1, -1))
            else addView(c.text(o.providerName, 15f).apply { gravity = Gravity.CENTER; setPadding(c.dp(8), 0, c.dp(8), 0) }, LayoutParams(-1, -1))
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            isClickable = true
            clipChildren = false
            addView(box, LinearLayout.LayoutParams(-1, c.dp(84)))
            addView(c.text(caption, 15f, Ui.TEXT_DIM).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(c.dp(2), c.dp(8), 0, 0) })
            focusStyle(1.08f, 10f, box)
            setOnClickListener {
                if (pkg == null || caption == "Install") Watch.openStore(o) else Watch.play(o)
            }
        }
    }
}

@SuppressLint("ViewConstructor")
class LaunchPage(context: Context) : Page(context, "launch") {
    /** The embr logo: the flame, and the wordmark beneath in the same gradient as embr's own tiles. */
    private val ring = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(ImageView(context).apply { setImageResource(R.drawable.embr_mark) }, LinearLayout.LayoutParams(context.dp(88), context.dp(88)))
        addView(TextView(context).apply {
            text = "embr"
            typeface = Ui.bold(context)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            letterSpacing = -0.03f
            includeFontPadding = false
            addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
                val w = (v as TextView).paint.measureText("embr")
                val x = (r - l - w) / 2f
                v.paint.shader = android.graphics.LinearGradient(x, 0f, x + w, 0f, Ui.FLAME, null, android.graphics.Shader.TileMode.CLAMP)
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(8) })
    }
    private val heading = FillTitle(context)
    private val route = context.text("", 20f, Ui.TEXT_DIM).apply { gravity = Gravity.CENTER }
    private val log = context.text("", 15f, Ui.TEXT_DIM).apply {
        gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
        setLineSpacing(0f, 1.3f)
        setLines(2)
        ellipsize = TextUtils.TruncateAt.END
    }
    private var ready = false
    private val column = LinearLayout(context)
    private val shards = ShardsView(context)
    private val blackout = View(context).apply { setBackgroundColor(android.graphics.Color.BLACK); alpha = 0f }

    init {
        val c = context
        background = c.pageBackground()
        isFocusable = true
        addView(column.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(ring, LinearLayout.LayoutParams(-2, -2))
            addView(heading, LinearLayout.LayoutParams(-2, -2).apply { topMargin = c.dp(28) })
            addView(route, LinearLayout.LayoutParams(-2, -2).apply { topMargin = c.dp(8) })
            addView(log, LinearLayout.LayoutParams(c.dp(720), -2).apply { topMargin = c.dp(26) })
        }, LayoutParams(-2, -2, Gravity.CENTER))
        addView(shards, LayoutParams(-1, -1))
        addView(blackout, LayoutParams(-1, -1))
        refresh()
    }

    override fun focusFirst() { requestFocus() }

    /** 0 → 1 as the screen shatters toward the viewer and cuts to black, just before the app opens. */
    private fun shatter(t: Float) {
        val k = 1f + 0.9f * t * t
        column.scaleX = k; column.scaleY = k
        column.alpha = (1f - t * 1.6f).coerceAtLeast(0f)
        shards.progress = t
        blackout.alpha = (t * t).coerceIn(0f, 1f)
    }


    override fun onBack(): Boolean { Watch.cancelLaunch(); return true }

    override fun refresh() {
        val s = Watch.launchSeq ?: return
        heading.target = when (s.phase) {
            LaunchPhase.Connecting -> 0.7f
            LaunchPhase.Loading -> 0.92f
            LaunchPhase.Ready -> 1f
            LaunchPhase.Failed -> -1f
        }
        heading.text = when {
            s.phase == LaunchPhase.Failed -> "Couldn't open ${s.title.name}"
            s.viaVpn -> "Connecting to ${countryName(s.to)}"
            else -> "Opening ${s.service}"
        }
        route.text = s.service
        log.text = if (s.phase == LaunchPhase.Failed) (s.error ?: "") + "  ·  Press Back" else s.lines.lastOrNull().orEmpty()
        log.setTextColor(if (s.phase == LaunchPhase.Failed) 0xFFFF6B6B.toInt() else Ui.TEXT_DIM)
        if (s.phase == LaunchPhase.Ready && !ready) {
            ready = true
            shards.seed(s.title.tmdbId.toLong(), s.title.name + s.service + s.to)
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = 200
                duration = 1050
                interpolator = android.view.animation.PathInterpolator(0.4f, 0f, 1f, 1f)
                addUpdateListener { shatter(it.animatedValue as Float) }
                start()
            }
        }
    }
}

@SuppressLint("ViewConstructor")
class VpnPage(context: Context) : Page(context, "vpn") {
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var first: View? = null

    init {
        val c = context
        setBackgroundColor(0x66000000)
        val panel = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(c.dp(28), c.dp(32), c.dp(28), c.dp(28))
            background = GradientDrawable().apply { cornerRadius = c.dp(28).toFloat(); setColor(0xF0181210.toInt()) }
            addView(c.text("VPN", 30f, bold = true).apply { setPadding(c.dp(12), 0, 0, c.dp(16)) })
            addView(ScrollView(c).apply { isVerticalScrollBarEnabled = false; addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val m = c.dp(28)
        addView(panel, LayoutParams(c.dp(480), -1, Gravity.END).apply { setMargins(m, m, m, m) })
        refresh()
    }

    override fun focusFirst() { first?.requestFocus() }

    override fun refresh() {
        val focusedIndex = (0 until list.childCount).firstOrNull { list.getChildAt(it).hasFocus() }
        list.removeAllViews()
        val s = Watch.vpnState
        val on = (s as? VpnState.On)?.entry
        val status = when (s) {
            is VpnState.On -> "On · ${flag(s.entry.country)} ${countryName(s.entry.country)}" + (Watch.exitInfo?.let { " · $it" } ?: "")
            is VpnState.Switching -> "Switching to ${countryName(s.country)}…"
            is VpnState.Failed -> "Failed: ${s.message}"
            else -> "Off · using your own country"
        }
        first = list.panelRow(status, if (Watch.vpnBusy) "Working…" else if (on != null) "Press to turn off" else null) {
            if (on != null) Watch.disconnect()
        }
        val byCountry = Watch.configs.list().groupBy { it.country }.toSortedMap()
        for ((cc, entries) in byCountry) {
            if (cc == "??") continue
            list.panelRow("${flag(cc)}  ${countryName(cc)}", "${entries.size} server" + (if (entries.size > 1) "s" else ""), on?.country == cc) {
                if (on?.country != cc) Watch.connectCountry(cc)
            }
        }
        if (byCountry.isEmpty()) list.addView(context.text("No servers yet. Add WireGuard configs from VPN configuration.", 15f, Ui.TEXT_DIM).apply {
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(12))
        })
        list.panelRow("Phone setup", "Add servers and your TMDB key from your phone") { nav?.push(PhoneSetupPage(context)) }
        focusedIndex?.let { list.getChildAt(it.coerceAtMost(list.childCount - 1))?.requestFocus() }
    }
}

@SuppressLint("ViewConstructor")
class PhoneSetupPage(context: Context) : Page(context, "phone") {
    private val qr = ImageView(context)
    private val url = context.text("", 15f, Ui.TEXT_DIM).apply { gravity = Gravity.CENTER; alpha = 0.8f }
    private val servers = context.text("", 18f)
    private val home = context.text("", 18f)
    private val search = context.text("", 18f)
    private var shownUrl: String? = null
    private val back: TextView

    init {
        val c = context
        background = c.pageBackground()
        clipChildren = false

        back = c.text("‹   Back", 18f).apply {
            gravity = Gravity.CENTER
            setPadding(c.dp(22), c.dp(10), c.dp(26), c.dp(10))
            isFocusable = true
            isClickable = true
            val bg = GradientDrawable().apply { cornerRadius = c.dp(24).toFloat(); setColor(0x1AFFFFFF) }
            background = bg
            setTextColor(Ui.TEXT_DIM)
            setOnFocusChangeListener { v, has ->
                bg.setColor(if (has) 0x33FFFFFF else 0x1AFFFFFF)
                (v as TextView).setTextColor(if (has) Ui.TEXT else Ui.TEXT_DIM)
                v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(120).start()
            }
            setOnClickListener { nav?.pop() }
        }
        addView(back, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(c.dp(56), c.dp(44), 0, 0) })

        val mark = TextView(c).apply {
                text = "embr"
                typeface = Ui.bold(c)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                letterSpacing = -0.03f
                includeFontPadding = false
                addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
                    (v as TextView).paint.shader = android.graphics.LinearGradient(0f, 0f, (r - l).toFloat(), 0f, Ui.FLAME, null, android.graphics.Shader.TileMode.CLAMP)
                }
            }

        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(c.dp(24), c.dp(24), c.dp(24), c.dp(18))
            background = GradientDrawable().apply { cornerRadius = c.dp(28).toFloat(); setColor(0x14FFFFFF) }
            addView(FrameLayout(c).apply {
                setPadding(c.dp(14), c.dp(14), c.dp(14), c.dp(14))
                background = GradientDrawable().apply { cornerRadius = c.dp(18).toFloat(); setColor(Color.WHITE) }
                addView(qr, LayoutParams(c.dp(232), c.dp(232)))
            })
            addView(url, LinearLayout.LayoutParams(-2, -2).apply { topMargin = c.dp(14) })
        }

        val right = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(c.text("Set up from your phone", 34f, bold = true).apply { letterSpacing = -0.02f })
            addView(c.text("Scan the code with your phone's camera. Your phone needs to be on the same Wi-Fi as this TV.", 18f, Ui.TEXT_DIM).apply {
                setPadding(0, c.dp(10), 0, c.dp(20)); setLineSpacing(0f, 1.2f)
            })
            for ((n, t) in listOf(
                "1" to "Add your VPN's WireGuard files",
                "2" to "Add a TMDB key, if you have your own",
                "3" to "Set your home country and audio language",
            )) addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, c.dp(6), 0, c.dp(6))
                addView(c.text(n, 15f, Color.BLACK, bold = true).apply {
                    gravity = Gravity.CENTER
                    background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Ui.FLAME[0], Ui.FLAME[2])).apply { shape = GradientDrawable.OVAL }
                }, LinearLayout.LayoutParams(c.dp(28), c.dp(28)))
                addView(c.text(t, 18f), LinearLayout.LayoutParams(-2, -2).apply { marginStart = c.dp(14) })
            })
            addView(FrameLayout(c).apply {
                background = GradientDrawable().apply { cornerRadius = c.dp(20).toFloat(); setColor(0x14FFFFFF) }
                addView(mark, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, c.dp(22), c.dp(18)) })
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(c.dp(22), c.dp(14), c.dp(22), c.dp(14))
                for ((label, value) in listOf("VPN servers" to servers, "Home country" to home, "Search" to search)) addView(LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, c.dp(6), 0, c.dp(6))
                    addView(c.text(label, 16f, Ui.TEXT_DIM), LinearLayout.LayoutParams(c.dp(150), -2))
                    addView(value)
                })
            })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(24) })
        }
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(card)
            addView(right, LinearLayout.LayoutParams(c.dp(520), -2).apply { marginStart = c.dp(56) })
        }, LayoutParams(-2, -2, Gravity.CENTER))
        Watch.startLan()
        refresh()
    }

    override fun focusFirst() { back.requestFocus() }

    override fun onClosed() = Watch.stopLan()

    override fun refresh() {
        val u = Watch.lanUrl
        if (u != shownUrl) {
            shownUrl = u
            url.text = u ?: "Starting… (is the TV on Wi-Fi or Ethernet?)"
            qr.setImageBitmap(u?.let { qrBitmap(it, context.dp(260)) })
        }
        val cfgs = Watch.configs.list()
        val countries = cfgs.map { it.country }.distinct().size
        servers.text = if (cfgs.isEmpty()) "None yet" else "${cfgs.size} in $countries ${if (countries == 1) "country" else "countries"}"
        home.text = Watch.settings.homeCountry?.let { countryName(it) } ?: "Not set"
        search.text = if (Watch.settings.tmdbKey != null) "Ready" else "Needs a TMDB key"
    }

    private fun qrBitmap(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(
            EncodeHintType.MARGIN to 0,
        ))
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF120C0A.toInt() else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.RGB_565)
    }
}

/** Swallows a key so a page can stop it reaching Home underneath. */
internal fun isBack(e: KeyEvent) = e.keyCode == KeyEvent.KEYCODE_BACK

/** The launch heading as a loading bar. */
@SuppressLint("ViewConstructor")
class FillTitle(context: Context) : View(context) {
    var text: String = ""
        set(v) { if (v != field) { field = v; requestLayout(); invalidate() } }
    var target = 0f
        set(v) { field = v; invalidate() }

    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Ui.bold(context)
        textSize = context.resources.displayMetrics.scaledDensity * 30f
        letterSpacing = -0.02f
    }
    private val atop = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
    private val fill = android.graphics.Paint().apply { xfermode = atop }
    private val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { xfermode = atop }
    private val letters = android.graphics.Paint(paint).apply { color = 0xFFFFFFFF.toInt() }
    private val rnd = java.util.Random()
    /** Packets: x (0..1 of the text), y (0..1), speed, length. */
    private val packets = Array(26) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), 0.25f + rnd.nextFloat() * 0.5f, 0.03f + rnd.nextFloat() * 0.05f) }
    private var shown = 0f
    private var last = 0L

    override fun onMeasure(w: Int, h: Int) {
        val fm = paint.fontMetrics
        setMeasuredDimension(paint.measureText(text).toInt() + 8, (fm.descent - fm.ascent).toInt() + 8)
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val now = android.os.SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0f else ((now - last) / 1000f).coerceAtMost(0.1f)
        last = now
        val w = width.toFloat(); val h = height.toFloat()
        val baseline = h / 2f - (paint.ascent() + paint.descent()) / 2f
        val failed = target < 0f

        paint.color = if (failed) 0xFFFF6B6B.toInt() else 0x59FFFFFF
        canvas.drawText(text, 4f, baseline, paint)
        if (failed) return

        val cap = if (target >= 1f) 1f else target + (1f - target) * 0.6f
        shown = if (shown < target - 0.002f) shown + (target - shown) * (1f - kotlin.math.exp(-dt * 2.5f))
            else minOf(cap, shown + dt * 0.012f)
        val edge = 4f + (w - 8f) * shown.coerceIn(0f, 1f)

        val layer = canvas.saveLayer(0f, 0f, w, h, null)
        canvas.clipRect(0f, 0f, edge, h)
        canvas.drawText(text, 4f, baseline, letters)
        fill.shader = android.graphics.LinearGradient(4f, 0f, w - 4f, 0f, Ui.FLAME, null, android.graphics.Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, edge, h, fill)
        for (p in packets) {
            p[0] += p[2] * dt
            if (p[0] > 1f) { p[0] = -p[3]; p[1] = rnd.nextFloat() }
            val x1 = 4f + (w - 8f) * p[0]
            val x0 = x1 - (w - 8f) * p[3]
            if (x0 > edge) continue
            val y = h * (0.2f + 0.6f * p[1])
            dot.shader = android.graphics.LinearGradient(x0, y, minOf(x1, edge), y, 0x00FFFFFF, 0xFFFFFFFF.toInt(), android.graphics.Shader.TileMode.CLAMP)
            dot.strokeWidth = h * 0.06f
            canvas.drawLine(x0, y, minOf(x1, edge), y, dot)
        }
        canvas.restoreToCount(layer)
        postInvalidateOnAnimation()
    }
}

/** Pixels and letters bursting outward from the centre and toward the viewer as [progress] goes 0 → 1. */
private class ShardsView(context: Context) : View(context) {
    private class Shard(val x: Float, val y: Float, val size: Float, val speed: Float, val color: Int, val glyph: String?)
    private var list: List<Shard> = emptyList()
    private val box = android.graphics.Paint()
    private val letters = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.bold(context) }
    private val density = resources.displayMetrics.density
    var progress = 0f
        set(v) { field = v; invalidate() }

    fun seed(seed: Long, text: String) {
        val rnd = java.util.Random(seed)
        val chars = (text + "0123456789<>/#").filter { !it.isWhitespace() }.ifEmpty { "embr" }
        val cols = Ui.FLAME + Ui.TEXT
        list = List(240) {
            val glyph = if (rnd.nextFloat() < 0.4f) chars[rnd.nextInt(chars.length)].toString() else null
            Shard(
                rnd.nextFloat(), rnd.nextFloat(),
                if (glyph != null) 10f + rnd.nextFloat() * 14f else 3f + rnd.nextFloat() * 9f,
                0.4f + rnd.nextFloat() * 1.4f, cols[rnd.nextInt(cols.size)], glyph,
            )
        }
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val s = progress
        if (s <= 0f || list.isEmpty()) return
        val cx = width / 2f; val cy = height / 2f
        val a = ((s / 0.12f).coerceAtMost(1f) * (1f - s).coerceAtLeast(0f) * 255).toInt()
        for (p in list) {
            val k = 1f + s * s * p.speed * 5f
            val x = cx + (p.x * width - cx) * k
            val y = cy + (p.y * height - cy) * k
            val grow = 1f + s * s * p.speed * 9f
            if (p.glyph == null) {
                val sz = p.size * grow
                box.color = p.color; box.alpha = a
                canvas.drawRect(x - sz / 2, y - sz / 2, x + sz / 2, y + sz / 2, box)
            } else {
                letters.color = p.color; letters.alpha = a
                letters.textSize = p.size * grow * density / 2f
                canvas.drawText(p.glyph, x, y, letters)
            }
        }
    }
}

