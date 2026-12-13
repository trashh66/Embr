package app.embr.watch

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import app.embr.AppEntry
import app.embr.Apps
import app.embr.HomePrefs
import app.embr.Ui
import app.embr.dp

/** A game as a tile: both teams' badges either side, the league along the bottom, LIVE when it's on. */
object MatchTile {
    const val W_DP = 240
    const val H_DP = 135

    fun render(c: Context, m: SportsMatch, homeLogo: Bitmap?, awayLogo: Bitmap?, scale: Float = 1f): Bitmap {
        val d = c.resources.displayMetrics.density * scale
        val w = (W_DP * d).toInt(); val h = (H_DP * d).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Ui.BG_TOP, Ui.BG_BOTTOM, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = android.graphics.RadialGradient(0f, h.toFloat(), w * 0.8f, 0x40FF8A1F, 0, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        val logo = 52 * d
        val cy = h * 0.42f
        fun badge(b: Bitmap?, cx: Float, name: String) {
            if (b != null) cv.drawBitmap(b, null, RectF(cx - logo / 2, cy - logo / 2, cx + logo / 2, cy + logo / 2), p)
            else {
                p.color = 0x22FFFFFF; cv.drawCircle(cx, cy, logo / 2, p)
                p.color = Ui.TEXT; p.textSize = 20 * d; p.textAlign = Paint.Align.CENTER; p.typeface = Ui.bold(c)
                cv.drawText(name.take(3).uppercase(), cx, cy + 7 * d, p)
            }
        }
        if (m.home.isNotEmpty() && m.away.isNotEmpty() && m.leagueSlug != "ufc" && m.leagueSlug != "f1") {
            badge(homeLogo, w * 0.25f, m.home)
            badge(awayLogo, w * 0.75f, m.away)
            p.color = Ui.TEXT; p.textAlign = Paint.Align.CENTER; p.typeface = Ui.bold(c)
            val mid = if (m.live && m.homeScore != null) "${m.homeScore} - ${m.awayScore}" else "v"
            p.textSize = (if (mid == "v") 20 else 24) * d
            cv.drawText(mid, w / 2f, cy + 8 * d, p)
        } else {
            p.color = Ui.TEXT; p.textAlign = Paint.Align.CENTER; p.typeface = Ui.bold(c); p.textSize = 17 * d
            val words = m.title.split(": ", limit = 2)
            cv.drawText(words.first().take(28), w / 2f, cy - 2 * d, p)
            if (words.size > 1) { p.textSize = 13 * d; p.color = Ui.TEXT_DIM; cv.drawText(words[1].take(34), w / 2f, cy + 18 * d, p) }
        }
        p.color = Ui.TEXT_DIM; p.textSize = 12 * d; p.typeface = Ui.medium(c); p.textAlign = Paint.Align.CENTER
        cv.drawText(m.league.ifEmpty { m.title }.take(32), w / 2f, h - 14 * d, p)
        if (m.live) {
            p.textSize = 11 * d; p.typeface = Ui.bold(c)
            val tw = p.measureText("LIVE") + 16 * d
            p.color = 0xFFE5322D.toInt(); cv.drawRoundRect(RectF(10 * d, 10 * d, 10 * d + tw, 30 * d), 10 * d, 10 * d, p)
            p.color = Color.WHITE; cv.drawText("LIVE", 10 * d + tw / 2, 24 * d, p)
        }
        return bmp
    }

    /** Fetches both badges, then calls [done] with the finished tile. */
    fun load(c: Context, m: SportsMatch, scale: Float = 1f, done: (Bitmap) -> Unit) {
        var home: Bitmap? = null; var away: Bitmap? = null
        var left = listOfNotNull(m.homeLogo, m.awayLogo).size
        if (left == 0) return
        val each = { if (--left <= 0) done(render(c, m, home, away, scale)) }
        m.homeLogo?.let { Images.get(it) { b -> home = b; each() } }
        m.awayLogo?.let { Images.get(it) { b -> away = b; each() } }
    }
}

/** A game: who, when, and where you can watch it (at home, or through the VPN). */
@SuppressLint("ViewConstructor")
class SportsPage(context: Context) : Page(context, "game") {
    private val main = Handler(Looper.getMainLooper())
    private var first: View? = null

    init {
        val c = context
        background = c.pageBackground()
        val m = Watch.match
        if (m != null) {
            val art = ImageView(c).apply {
                setImageBitmap(MatchTile.render(c, m, null, null, 2f))
                clipToOutline = true
                outlineProvider = Rounded(c.dp(18).toFloat())
            }
            MatchTile.load(c, m, 2f) { art.setImageBitmap(it) }
            val info = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                addView(c.text(m.title, 32f, bold = true).apply { letterSpacing = -0.02f; maxLines = 2 })
                addView(c.text(Sports.whenLabel(m, HomePrefs.clock == 1), 20f, if (m.live) 0xFFFF6B6B.toInt() else Ui.TEXT).apply { setPadding(0, c.dp(8), 0, 0) })
                addView(c.text(listOfNotNull(m.league.ifEmpty { null }, m.venue).joinToString("  ·  "), 16f, Ui.TEXT_DIM).apply { setPadding(0, c.dp(6), 0, c.dp(8)) })
                whereToWatch(this, m)
            }
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                addView(art, LinearLayout.LayoutParams(c.dp(300), c.dp(169)))
                addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = c.dp(40) })
            }, LayoutParams(-1, -2, Gravity.CENTER_VERTICAL).apply { marginStart = c.dp(64); marginEnd = c.dp(48) })
        }
    }

    private fun whereToWatch(into: LinearLayout, m: SportsMatch) {
        val c = context
        val apps = Apps.entries
        fun installed(o: Sports.Option): AppEntry? = apps.firstOrNull { a -> o.appWords.any { w -> a.label.lowercase().let { it == w || it.startsWith("$w ") || it.contains(w) && w.length > 3 } } }
        val home = Watch.hereCountry()
        val vpn = Watch.vpnCountries()
        match = m
        val options = Sports.whereToWatch(m)
        val here = options.filter { it.country == home && installed(it) != null }
        val lang = Watch.settings.audioLang
        fun yours(o: Sports.Option) = Sports.language(o.country) == lang
        fun caption(o: Sports.Option) = countryName(o.country) +
            (if (yours(o)) "" else Sports.language(o.country)?.let { "  ·  " + java.util.Locale(it).getDisplayLanguage(java.util.Locale(lang)) } ?: "")
        val viaVpn = options.filter { it.country != home && it.country in vpn && installed(it) != null }.sortedBy { if (yours(it)) 0 else 1 }
        val getApp = options.filter { installed(it) == null && (it.country == home || it.country in vpn) && yours(it) }.distinctBy { it.service }
        val inYourLanguage = here.isNotEmpty() || viaVpn.any { yours(it) }
        val missing = options.filter { it.country != home && it.country !in vpn }
        if (here.isNotEmpty()) section(into, "Watch now", here.map { it to "Here" }) { o -> open(installed(o)!!, null) }
        if (viaVpn.isNotEmpty()) section(into, "Watch through the VPN", viaVpn.map { it to caption(it) }) { o -> open(installed(o)!!, o.country) }
        if (!inYourLanguage && getApp.isNotEmpty()) section(into, if (viaVpn.isEmpty()) "Get the app" else "Get the app, for ${java.util.Locale(lang).getDisplayLanguage(java.util.Locale(lang))} commentary", getApp.map { it to "${it.service} · ${countryName(it.country)}" }) { o -> Watch.searchStore(o.service) }
        if (here.isEmpty() && viaVpn.isEmpty() && missing.isNotEmpty()) into.addView(c.text(
            "It's on " + missing.distinctBy { it.country }.take(3).joinToString(", ") { "${it.service} in ${countryName(it.country)}" } +
                ", but you'll need a VPN configuration file for that country to watch it. Add one in Settings › VPN › VPN configuration.", 16f, Ui.TEXT_DIM,
        ).apply { setPadding(0, c.dp(12), 0, 0); setLineSpacing(0f, 1.25f) })
        if (options.isEmpty()) into.addView(c.text("embr doesn't know who shows this one yet.", 16f, Ui.TEXT_DIM).apply { setPadding(0, c.dp(12), 0, 0) })
    }

    private fun section(into: LinearLayout, label: String, items: List<Pair<Sports.Option, String>>, pick: (Sports.Option) -> Unit) {
        val c = context
        into.addView(c.text(label, 17f, Ui.TEXT_DIM).apply { setPadding(0, c.dp(12), 0, c.dp(2)) })
        val line = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        for ((o, caption) in items) {
            val pkg = Apps.entries.firstOrNull { a -> o.appWords.any { a.label.lowercase().contains(it) } }?.pkg
            val tile = pkg?.let { Apps.tile(it) }
            val box = FrameLayout(c).apply {
                clipToOutline = true
                outlineProvider = Rounded(c.dp(10).toFloat())
                setBackgroundColor(Ui.TILE_BG)
                if (tile != null) addView(ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(tile) }, LayoutParams(-1, -1))
                else addView(c.text(o.service, 15f).apply { gravity = Gravity.CENTER }, LayoutParams(-1, -1))
            }
            val card = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                isFocusable = true
                isClickable = true
                clipChildren = false
                addView(box, LinearLayout.LayoutParams(-1, c.dp(84)))
                addView(c.text(caption, 15f, Ui.TEXT_DIM).apply { maxLines = 2; setPadding(c.dp(2), c.dp(8), 0, 0) })
                focusStyle(1.08f, 10f, box)
                setOnClickListener { picked = o; pick(o) }
            }
            if (first == null) first = card
            line.addView(card, LinearLayout.LayoutParams(c.dp(170), -2).apply { marginEnd = c.dp(20) })
        }
        into.addView(HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setPadding(c.dp(12), c.dp(10), c.dp(48), c.dp(6))
            addView(line)
        }, LinearLayout.LayoutParams(-1, -2).apply { marginStart = -c.dp(12) })
    }

    private var match: SportsMatch? = null
    private var picked: Sports.Option? = null

    /** Opens the app (at its sport page when embr knows the link), connecting the VPN to [country] first when it's from abroad. */
    private fun open(a: AppEntry, country: String?) {
        val go = {
            val uri = picked?.let { o -> match?.let { Sports.link(o, it) } }
            val deep = uri?.let {
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(it)).setPackage(a.pkg)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (deep == null || runCatching { context.startActivity(deep) }.isFailure) context.startActivity(Apps.intentFor(a))
        }
        val service = picked?.service ?: a.label
        Watch.playSport(match ?: return, service, a.pkg, country ?: Watch.settings.homeCountry ?: "AU") { go() }
    }

    override fun focusFirst() { (first ?: this).requestFocus() }
    override fun refresh() {}
}
