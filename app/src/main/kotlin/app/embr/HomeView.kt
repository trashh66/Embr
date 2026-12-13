package app.embr

import android.animation.ObjectAnimator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.FocusFinder
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import app.embr.watch.DetailPage
import app.embr.watch.LaunchPage
import app.embr.watch.Nav
import app.embr.watch.Page
import app.embr.watch.PhoneSetupPage
import app.embr.watch.SearchPage
import app.embr.watch.VpnPage
import app.embr.watch.Watch
import kotlin.math.PI
import kotlin.math.sin

/** Where focus was last, shared by the overlay and HomeActivity so a hand-off keeps your place. */
object HomeState {
    var focusedKey: String? = null
    /** Set by a Home press: each view closes its Settings panel when it next shows. */
    var homePressedAt = 0L

    /** Open pages (search, a title...) by key, so the overlay → HomeActivity hand-off keeps them. */
    val pages = ArrayList<String>()

    /** Which app each row (by title) has under its focus spot. */
    val rowPos = HashMap<String, String>()

    /** True while Fire OS is holding app starts after a Home press (the overlay is showing). */
    var held = false

    /** What was picked while [held] (intent and key); opened once, when the hold ends. */
    var pendingLaunch: Pair<android.content.Intent, String>? = null
}

/** The home screen, built in code. */
@SuppressLint("ViewConstructor")
class HomeView(context: Context) : FrameLayout(context), Nav {

    private val rowsBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        setPadding(0, context.dp(20), 0, context.dp(48))
    }
    private val scroll = FadeScroll(context).apply {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        overScrollMode = OVER_SCROLL_NEVER
        addView(rowsBox)
    }
    private val rows = ArrayList<CarouselRow>()
    private val stack = ArrayList<Page>()
    private val onWatch: () -> Unit = { onWatchChanged() }
    private val embers = EmberView(context)
    private val clock = TextClock(context)
    /** Shown at the top of Home while the Home button setting is off, so it's one press to fix. */
    private val homeOff = TextView(context).apply {
        text = "The Home button isn't set to open embr.  Turn it on  ›"
        setTextColor(Ui.TEXT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        typeface = Ui.medium(context)
        isFocusable = true
        isClickable = true
        setPadding(context.dp(20), context.dp(12), context.dp(20), context.dp(12))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = context.dp(14).toFloat(); setColor(0x33FF8A1F)
        }
        setOnFocusChangeListener { v, has -> v.alpha = if (has) 1f else 0.8f }
        setOnClickListener {
            open(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS), "settings:a11y")
        }
        visibility = GONE
    }

    private val search: View
    private val vpnChip: View
    private val logo: View
    /** The flame mark with room around it, and the same with a soft glow that follows its shape. */
    private val markPlain: android.graphics.Bitmap
    private val markGlow: android.graphics.Bitmap
    /** The VPN globe: lit with the flame gradient while a VPN is on, faint while off. */
    private val globeOn: android.graphics.Bitmap
    private val globeOnGlow: android.graphics.Bitmap
    private val globeOff: android.graphics.Bitmap
    private val globeOffGlow: android.graphics.Bitmap
    private val wifiPlain: android.graphics.Bitmap
    private val wifiGlow: android.graphics.Bitmap
    /** Opens Fire TV's network settings, to change Wi-Fi. */
    private val wifiIcon: ImageView

    /** [src] with room around it, and the same with a soft orange glow that follows its shape. */
    private fun withGlow(src: android.graphics.Bitmap): Pair<android.graphics.Bitmap, android.graphics.Bitmap> {
        val gm = GLOW_MARGIN
        val plain = android.graphics.Bitmap.createBitmap(src.width + 2 * gm, src.height + 2 * gm, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(plain).drawBitmap(src, gm.toFloat(), gm.toFloat(), null)
        val lit = android.graphics.Bitmap.createBitmap(plain.width, plain.height, android.graphics.Bitmap.Config.ARGB_8888)
        val off = IntArray(2)
        val halo = plain.extractAlpha(android.graphics.Paint().apply {
            maskFilter = android.graphics.BlurMaskFilter(18f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }, off)
        android.graphics.Canvas(lit).apply {
            val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply { color = 0xFFFF8A1F.toInt() }
            drawBitmap(halo, off[0].toFloat(), off[1].toFloat(), p)
            p.alpha = 150
            drawBitmap(halo, off[0].toFloat(), off[1].toFloat(), p)
            drawBitmap(plain, 0f, 0f, null)
        }
        halo.recycle()
        return plain to lit
    }

    /** A small line-drawn globe, the same size as the embr mark's source so they share [GLOW_MARGIN]. */
    private fun globe(on: Boolean, tint: Int = Ui.TEXT_DIM): android.graphics.Bitmap {
        val size = 96
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 7f
            if (on) shader = android.graphics.LinearGradient(0f, size.toFloat(), size.toFloat(), 0f, Ui.FLAME, null, android.graphics.Shader.TileMode.CLAMP)
            else color = tint
        }
        val r = size / 2f - 6f
        val cx = size / 2f
        c.drawCircle(cx, cx, r, p)
        c.drawOval(cx - r * 0.42f, cx - r, cx + r * 0.42f, cx + r, p)
        c.drawLine(cx, cx - r, cx, cx + r, p)
        c.drawLine(cx - r, cx, cx + r, cx, p)
        val y = r * 0.5f
        val half = kotlin.math.sqrt(r * r - y * y)
        c.drawLine(cx - half, cx - y, cx + half, cx - y, p)
        c.drawLine(cx - half, cx + y, cx + half, cx + y, p)
        return bmp
    }

    /** Wi-Fi in the globe's style: three thin arcs over a dot, same colour and line weight. */
    private fun wifi(tint: Int = Ui.TEXT_DIM): android.graphics.Bitmap {
        val size = 96
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 7f
            strokeCap = android.graphics.Paint.Cap.ROUND
            color = tint
        }
        val cx = size / 2f
        val cy = size * 0.82f
        for (r in floatArrayOf(22f, 44f, 66f)) {
            c.drawArc(cx - r, cy - r, cx + r, cy + r, 225f, 90f, false, p)
        }
        p.style = android.graphics.Paint.Style.FILL
        c.drawCircle(cx, cy, 7.5f, p)
        return bmp
    }

    private fun globeImage(focused: Boolean): android.graphics.Bitmap {
        val on = Watch.vpnState is app.anyware.vpn.VpnState.On
        return if (on) (if (focused) globeOnGlow else globeOn) else (if (focused) globeOffGlow else globeOff)
    }
    private val content: LinearLayout
    private val settings = SettingsPanel(context, { intent, key -> open(intent, key) }, { push(PhoneSetupPage(context)) }, { val f = findFocus(); bind(); f?.requestFocus() }).apply { visibility = GONE }

    init {
        Watch.init(context)
        val mark = withGlow(android.graphics.BitmapFactory.decodeResource(resources, R.drawable.embr_mark))
        markPlain = mark.first; markGlow = mark.second
        val lit = withGlow(globe(on = true))
        globeOn = lit.first; globeOnGlow = lit.second
        val dark = withGlow(globe(on = false))
        globeOff = dark.first; globeOffGlow = withGlow(globe(on = false, tint = Ui.TEXT)).second
        wifiPlain = withGlow(wifi()).first; wifiGlow = withGlow(wifi(Ui.TEXT)).second
        background = LayerDrawable(
            arrayOf(
                GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Ui.BG_TOP, Ui.BG_BOTTOM)),
                glow(Ui.GLOW_WARM, 0.1f, 1.0f, 720),
                glow(Ui.GLOW_PINK, 0.95f, 0.0f, 620),
            )
        )
        clipChildren = false
        addView(embers, LayoutParams(-1, -1))
        addView(FrostView(context), LayoutParams(-1, -1))

        search = pill(context.getString(R.string.search_hint), R.drawable.ic_search).apply {
            tag = KEY_SEARCH
            id = generateViewId()
            minimumWidth = context.dp(360)
            foreground = SpinBorder(context.dp(24).toFloat(), context.dp(3).toFloat()).apply { alpha = 0 }
            setOnClickListener { push(SearchPage(context)) }
        }
        vpnChip = ImageView(context).apply {
            tag = KEY_VPN
            setImageBitmap(globeImage(false))
            contentDescription = "VPN: " + Watch.chipLabel()
            isFocusable = true
            isClickable = true
            setOnClickListener { push(VpnPage(context)) }
            onFocusChangeListener = OnFocusChangeListener { v, has -> onFocus(v, has) }
        }
        wifiIcon = ImageView(context).apply {
            tag = KEY_WIFI
            setImageBitmap(wifiPlain)
            contentDescription = "Network"
            isFocusable = true
            isClickable = true
            setOnClickListener { open(android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS), KEY_WIFI) }
            onFocusChangeListener = OnFocusChangeListener { v, has -> onFocus(v, has) }
        }
        logo = ImageView(context).apply {
            tag = KEY_SETTINGS
            setImageBitmap(markPlain)
            contentDescription = context.getString(R.string.settings)
            isFocusable = true
            isClickable = true
            setOnClickListener { openSettings() }
            onFocusChangeListener = OnFocusChangeListener { v, has -> onFocus(v, has) }
        }

        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(context.dp(48), context.dp(28), context.dp(48), context.dp(6))
            val h = context.dp(36) * markPlain.height / (markPlain.height - 2 * GLOW_MARGIN)
            val extra = (h - context.dp(36)) / 2
            addView(logo, LinearLayout.LayoutParams(h, h).apply {
                marginStart = -extra
                marginEnd = context.dp(20) - extra
                topMargin = -extra
                bottomMargin = -extra
            })
            addView(search)
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            val g = context.dp(22) * globeOn.height / (globeOn.height - 2 * GLOW_MARGIN)
            val ge = (g - context.dp(22)) / 2
            addView(vpnChip, LinearLayout.LayoutParams(g, g).apply {
                marginEnd = context.dp(14) - ge
                topMargin = -ge
                bottomMargin = -ge
            })
            addView(wifiIcon, LinearLayout.LayoutParams(g, g).apply {
                topMargin = -ge
                bottomMargin = -ge
                marginStart = -ge
                marginEnd = -ge
            })
            addView(clock.apply {
                setTextColor(Ui.TEXT_DIM)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                typeface = Ui.bold(context)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(18) })
        }

        content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(top, LinearLayout.LayoutParams(-1, -2))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        addView(content, LayoutParams(-1, -1))
        val m = context.dp(28)
        addView(settings, LayoutParams(context.dp(480), -1, Gravity.END).apply { setMargins(m, m, m, m) })

        bind()
    }

    /** Rebuilds the rows from [Apps], keeping focus where it was. */
    private var boundRecents = -1
    private var boundHistory = -1

    /** Keep Watching: titles you opened through embr. */
    private fun keepWatchingRow() {
        boundHistory = Watch.historyVersion
        val history = Watch.history()
        if (history.isEmpty()) return
        val title = "Keep Watching"
        rowsBox.addView(TextView(context).apply {
            text = title
            setTextColor(Ui.TEXT_DIM)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Ui.medium(context)
            setPadding(context.dp(CarouselRow.ANCHOR_DP + 2), context.dp(14), 0, 0)
        })
        val byKey = history.associateBy { "${it.title.type}:${it.title.tmdbId}" }
        val items = history.map { w ->
            val service = app.anyware.core.services.ServiceRegistry.byId(w.serviceId)?.displayName ?: w.serviceId
            val where = if (w.country == Watch.settings.homeCountry) service else "$service  ${app.embr.watch.flag(w.country)} ${w.country}"
            CarouselItem("${w.title.type}:${w.title.tmdbId}", "${w.title.name}  ·  $where", null)
        }
        val r = CarouselRow(context, title, items, TILE_W, TILE_H, TILE_GAP, captions = true) { item ->
            byKey[item.key]?.let { Watch.resume(it) }
        }.apply {
            tag = "row:$title"
            id = generateViewId()
            onFocusChangeListener = OnFocusChangeListener { v, has -> onFocus(v, has) }
        }
        items.forEachIndexed { i, item ->
            app.embr.watch.Images.get(history[i].title.backdropUrl(300) ?: history[i].title.posterUrl(185)) { bmp -> item.bitmap = bmp; r.bitmapReady() }
        }
        rows += r
        rowsBox.addView(r, LinearLayout.LayoutParams(-1, -2))
    }

    /** Applies Settings › Home screen: rows, clock and embers. */
    fun applyHomePrefs() {
        val fmt = if (HomePrefs.clock == 1) "h:mm" else "HH:mm"
        clock.format12Hour = fmt; clock.format24Hour = fmt
        clock.visibility = if (HomePrefs.clock == 2) GONE else VISIBLE
        val ember = if (HomePrefs.embers) VISIBLE else GONE
        if (embers.visibility != ember) { embers.visibility = ember; if (ember == VISIBLE) embers.kick() }
    }

    /** Checks the Home button setting; call on resume. */
    fun refreshHomeBanner() {
        val me = android.content.ComponentName(context, HomeKeyService::class.java).flattenToString()
        val on = (android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(':').any { it.equals(me, ignoreCase = true) }
        homeOff.visibility = if (on) GONE else VISIBLE
        if (!on && !recheckQueued) { recheckQueued = true; postDelayed({ recheckQueued = false; refreshHomeBanner() }, 5500) }
    }
    private var recheckQueued = false

    fun bind() {
        HomePrefs.init(context)
        applyHomePrefs()
        Recents.init(context)
        boundRecents = Recents.version
        val keep = HomeState.focusedKey
        rowsBox.removeAllViews()
        rows.clear()
        (homeOff.parent as? android.view.ViewGroup)?.removeView(homeOff)
        rowsBox.addView(homeOff, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = context.dp(CarouselRow.ANCHOR_DP); topMargin = context.dp(8); bottomMargin = context.dp(4)
        })
        refreshHomeBanner()
        for (row in Categories.rows(Apps.entries)) {
            rowsBox.addView(TextView(context).apply {
                text = row.title
                setTextColor(Ui.TEXT_DIM)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Ui.medium(context)
                setPadding(context.dp(CarouselRow.ANCHOR_DP + 2), context.dp(14), 0, 0)
            })
            val byPkg = row.apps.associateBy { it.pkg }
            val items = row.apps.map { CarouselItem(it.pkg, it.label, Apps.tile(it.pkg)) }.toMutableList()
            if (row.title == "Apps") items += CarouselItem(KEY_FILES, "Files", Apps.builtinTile(context, KEY_FILES, "Files"))
            val r = CarouselRow(context, row.title, items) { item ->
                if (item.key == KEY_FILES) push(app.embr.watch.FilesPage(context))
                else byPkg[item.key]?.let { open(Apps.intentFor(it), it.pkg) }
            }.apply {
                tag = "row:" + row.title
                id = generateViewId()
                onFocusChangeListener = OnFocusChangeListener { v, has -> onFocus(v, has) }
            }
            rows += r
            rowsBox.addView(r, LinearLayout.LayoutParams(-1, -2))
        }
        if (HomePrefs.keepWatching) keepWatchingRow() else boundHistory = Watch.historyVersion
        rows.firstOrNull()?.nextFocusUpId = search.id
        restoreFocus(keep)
    }

    /** Starts the embers once Home has finished loading, so they never stutter while it loads. */
    fun startEmbers() {
        Embers.begin()
        embers.kick()
        Watch.start()
    }

    /** Opens something now, or, during Fire OS's hold after Home, once the hold ends. */
    private fun open(intent: android.content.Intent, key: String) {
        if (HomeState.held) {
            HomeState.pendingLaunch = intent to key
            showPending(key)
        } else {
            Apps.start(context, intent, key)
        }
    }

    override fun push(p: Page) {
        if (settings.visibility == VISIBLE) closeSettings()
        p.nav = this
        (stack.lastOrNull() ?: content).descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        stack += p
        HomeState.pages.clear(); stack.mapTo(HomeState.pages) { it.key }
        addView(p, LayoutParams(-1, -1))
        p.alpha = 0f
        p.animate().alpha(1f).setDuration(140).start()
        p.focusFirst()
    }

    override fun pop() {
        val p = stack.removeLastOrNull() ?: return
        HomeState.pages.clear(); stack.mapTo(HomeState.pages) { it.key }
        p.onClosed()
        removeView(p)
        val top = stack.lastOrNull()
        if (top != null) {
            top.descendantFocusability = FOCUS_AFTER_DESCENDANTS
            top.refresh()
            top.focusFirst()
        } else {
            content.descendantFocusability = FOCUS_AFTER_DESCENDANTS
            restoreFocus()
        }
    }

    private fun popAll() { while (stack.isNotEmpty()) pop() }

    /** Rebuilds the pages the other HomeView (overlay or activity) had open. */
    private fun syncPages() {
        if (stack.map { it.key } == HomeState.pages) return
        val want = HomeState.pages.toList()
        while (stack.isNotEmpty()) { val p = stack.removeAt(stack.lastIndex); p.onClosed(); removeView(p) }
        content.descendantFocusability = FOCUS_AFTER_DESCENDANTS
        for (k in want) when (k) {
            "search" -> push(SearchPage(context))
            "detail" -> if (Watch.detail != null) push(DetailPage(context))
            "vpn" -> push(VpnPage(context))
            "phone" -> push(PhoneSetupPage(context))
            "files" -> push(app.embr.watch.FilesPage(context))
        }
    }

    private fun onWatchChanged() {
        (vpnChip as ImageView).setImageBitmap(globeImage(vpnChip.hasFocus()))
        vpnChip.contentDescription = "VPN: " + Watch.chipLabel()
        val top = stack.lastOrNull()
        if (Watch.launchSeq != null && top !is LaunchPage) push(LaunchPage(context))
        else if (Watch.launchSeq == null && top is LaunchPage) pop()
        stack.forEach { it.refresh() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Watch.listen(onWatch)
        onWatchChanged()
    }

    override fun onDetachedFromWindow() {
        Watch.unlisten(onWatch)
        super.onDetachedFromWindow()
    }

    fun openSettings() {
        settings.reset()
        settings.refresh()
        content.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        settings.visibility = VISIBLE
        settings.translationX = context.dp(60).toFloat()
        settings.alpha = 0f
        settings.animate().translationX(0f).alpha(1f).setDuration(160).start()
        settings.focusFirst()
    }

    fun closeSettings() {
        settings.visibility = GONE
        content.descendantFocusability = FOCUS_AFTER_DESCENDANTS
        logo.requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (stack.isNotEmpty() && event.keyCode == KeyEvent.KEYCODE_BACK && settings.visibility != VISIBLE) {
            if (event.action == KeyEvent.ACTION_UP && !stack.last().onBack()) pop()
            return true
        }
        if (settings.visibility == VISIBLE && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !settings.onBack()) closeSettings()
            return true
        }
        val used = super.dispatchKeyEvent(event)
        (findFocus() as? CarouselRow)?.let { r -> r.focusedItem?.let { HomeState.rowPos[r.title] = it.key } }
        return used
    }

    /** Marks the tile of the app that will open when Fire OS's hold ends (null clears it). */
    fun showPending(pkg: String?) = rows.forEach { it.setPending(pkg) }

    /** Puts focus back on the last focused item, or the first app. */
    private var seenHomePress = 0L

    fun restoreFocus(key: String? = HomeState.focusedKey) {
        if (seenHomePress != HomeState.homePressedAt) {
            seenHomePress = HomeState.homePressedAt
            if (settings.visibility == VISIBLE) { settings.visibility = GONE; content.descendantFocusability = FOCUS_AFTER_DESCENDANTS }
        }
        if (boundRecents != Recents.version || boundHistory != Watch.historyVersion) { bind(); return }
        syncPages()
        if (stack.isNotEmpty()) { if (stack.last().findFocus() == null) stack.last().focusFirst(); return }
        for (r in rows) r.jumpTo(HomeState.rowPos[r.title])
        val target = key?.let { findViewWithTag<View>(it) } ?: rows.firstOrNull() ?: search
        target.requestFocus()
    }

    /** Key handling for the overlay, whose window has no input focus: the service forwards keys here. */
    fun routeKey(e: KeyEvent): Boolean {
        if (findFocus() == null) restoreFocus()
        if (dispatchKeyEvent(e)) return true
        if (e.action != KeyEvent.ACTION_DOWN) return false
        val dir = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> FOCUS_RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> FOCUS_DOWN
            else -> return false
        }
        val cur = findFocus() ?: return false
        FocusFinder.getInstance().findNextFocus(this, cur, dir)?.requestFocus(dir)
        return true
    }

    private fun pill(label: String, icon: Int): TextView = TextView(context).apply {
        text = label
        isFocusable = true
        isClickable = true
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Ui.TEXT_DIM)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        typeface = Ui.medium(context)
        gravity = Gravity.CENTER_VERTICAL
        val h = context.dp(18)
        val v = context.dp(10)
        setPadding(h, v, h + context.dp(4), v)
        if (icon != 0) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawablePadding = context.dp(10)
        }
        background = GradientDrawable().apply {
            cornerRadius = context.dp(24).toFloat()
            setColor(Ui.PANEL)
        }
        foreground = outlineDrawable(24f)
        foreground.alpha = 0
        onFocusChangeListener = OnFocusChangeListener { v, has -> onFocus(v, has) }
    }

    private fun glow(color: Int, cx: Float, cy: Float, radiusDp: Int) = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        colors = intArrayOf(color, 0)
        gradientRadius = context.dp(radiusDp).toFloat()
        setGradientCenter(cx, cy)
    }

    private fun outlineDrawable(radiusDp: Float) = GradientDrawable().apply {
        cornerRadius = context.dp(radiusDp).toFloat()
        setStroke(context.dp(3), 0xFFFFFFFF.toInt())
        setColor(0)
    }

    private fun onFocus(v: View, has: Boolean) {
        if (v is CarouselRow) {
            if (has) {
                HomeState.focusedKey = v.tag as? String
            }
            return
        }
        val scale = if (has) (if (v === logo || v === vpnChip || v === wifiIcon) 1.15f else 1.04f) else 1f
        if (v === wifiIcon) (v as ImageView).setImageBitmap(if (has) wifiGlow else wifiPlain)
        if (v === logo) (v as ImageView).setImageBitmap(if (has) markGlow else markPlain)
        if (v === vpnChip) (v as ImageView).setImageBitmap(globeImage(has))
        v.translationZ = if (has) context.dp(4).toFloat() else 0f
        v.animate().scaleX(scale).scaleY(scale).setDuration(110).start()
        v.foreground?.alpha = if (has) 255 else 0
        (v.foreground as? SpinBorder)?.let { if (has) it.start() else it.stop() }
        if (v is TextView) v.setTextColor(if (has) Ui.TEXT else Ui.TEXT_DIM)
        if (has) HomeState.focusedKey = v.tag as? String
    }

    private class RoundedOutline(private val r: Float) : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) =
            outline.setRoundRect(0, 0, view.width, view.height, r)
    }

    companion object {
        const val KEY_SEARCH = "embr:search"
        const val KEY_VPN = "embr:vpn"
        const val KEY_SETTINGS = "embr:settings"
        private const val GLOW_MARGIN = 28
        const val KEY_FILES = "embr:files"
        const val KEY_WIFI = "embr:wifi"
        const val TILE_W = 134
        const val TILE_H = 76
        const val TILE_GAP = 12
    }

    /** Storage permission answered: the file browser redraws. */
    fun filesPermissionAnswered() {
        stack.filterIsInstance<app.embr.watch.FilesPage>().forEach { it.permissionAnswered() }
    }
}

/** Home's rows. */
internal class FadeScroll(context: Context) : ScrollView(context) {
    private var measuring = false
    private val tmp = android.graphics.Rect()

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: android.graphics.Rect?): Int =
        if (measuring) super.computeScrollDeltaToGetChildRectOnScreen(rect) else 0

    /** The first row snaps to the very top and the last to the very bottom, in one press. */
    override fun requestChildFocus(child: View?, focused: View?) {
        super.requestChildFocus(child, focused)
        val box = getChildAt(0) as? android.view.ViewGroup ?: return
        val f = focused ?: return
        var row: View = f
        while (row.parent !== box) row = (row.parent as? View) ?: return
        val rows = (0 until box.childCount).map { box.getChildAt(it) }.filter { it.visibility == View.VISIBLE }
        val max = (box.height - height).coerceAtLeast(0)
        val y = when {
            row === rows.firstOrNull { it is CarouselRow } -> 0
            row === rows.lastOrNull { it is CarouselRow } -> max
            else -> {
                f.getDrawingRect(tmp); offsetDescendantRectToMyCoords(f, tmp)
                measuring = true
                val dy = computeScrollDeltaToGetChildRectOnScreen(tmp)
                measuring = false
                scrollY + dy
            }
        }
        smoothScrollTo(0, y.coerceIn(0, max))
    }

    private val fade = context.dp(56).toFloat()
    private val eraser = android.graphics.Paint().apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
    }
    private var topShader: android.graphics.LinearGradient? = null
    private var bottomShader: android.graphics.LinearGradient? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        topShader = android.graphics.LinearGradient(0f, 0f, 0f, fade, 0xFF000000.toInt(), 0, android.graphics.Shader.TileMode.CLAMP)
        bottomShader = android.graphics.LinearGradient(0f, h - fade, 0f, h.toFloat(), 0, 0xFF000000.toInt(), android.graphics.Shader.TileMode.CLAMP)
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        val top = scrollY.toFloat()
        val w = width.toFloat(); val h = height.toFloat()
        if (scrollY <= 0) { super.dispatchDraw(canvas); return }
        val left = scrollX.toFloat()
        canvas.save()
        canvas.clipRect(left, top + fade, left + w, top + h)
        super.dispatchDraw(canvas)
        canvas.restore()
        val layer = canvas.saveLayer(left, top, left + w, top + fade, null)
        canvas.clipRect(left, top, left + w, top + fade)
        super.dispatchDraw(canvas)
        canvas.translate(left, top)
        eraser.shader = topShader; eraser.alpha = (255 * (scrollY / fade).coerceAtMost(1f)).toInt()
        canvas.drawRect(0f, 0f, w, fade, eraser)
        canvas.restoreToCount(layer)
    }
}

