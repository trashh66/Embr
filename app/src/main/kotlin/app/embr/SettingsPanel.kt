package app.embr

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Embr's settings, as a frosted panel on the right of the home screen. */
@SuppressLint("ViewConstructor")
class SettingsPanel(
    context: Context,
    private val open: (Intent, String) -> Unit,
    private val phoneSetup: () -> Unit,
    /** Home screen choices changed: rebuild Home. */
    private val homeChanged: () -> Unit,
) : LinearLayout(context) {

    /** Where [row] adds rows: the panel, or the scrolling list in the app pickers. */
    private var target: LinearLayout = this

    private var first: View? = null

    init {
        orientation = VERTICAL
        setPadding(context.dp(28), context.dp(32), context.dp(28), context.dp(28))
        background = GradientDrawable().apply {
            cornerRadius = context.dp(28).toFloat()
            setColor(0xF0181210.toInt())
        }
        elevation = context.dp(12).toFloat()
        isClickable = true
    }

    /** Which sub-menu is showing; null is the main list. */
    private var section: String? = null
    /** The main list's rows, by the sub-menu they open. */
    private val entries = HashMap<String?, View>()

    /** Rebuilds the rows (their subtitles show live state) and focuses the first. */
    fun refresh() {
        removeAllViews()
        first = null
        val c = context
        addView(TextView(c).apply {
            text = when (section) {
                "home" -> "Home screen"
                "vpn" -> "VPN"
                "system" -> "System"
                "hide" -> "Hide apps"
                "move" -> "Move apps"
                else -> c.getString(R.string.settings)
            }
            setTextColor(Ui.TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = Ui.bold(c)
            setPadding(c.dp(12), 0, 0, c.dp(20))
        })
        val homeOn = homeButtonOn()
        val scrolls = section == "home" || section == "hide" || section == "move"
        if (scrolls) {
            val list = LinearLayout(c).apply { orientation = VERTICAL }
            addView(android.widget.ScrollView(c).apply {
                isVerticalScrollBarEnabled = false
                isVerticalFadingEdgeEnabled = true
                setFadingEdgeLength(c.dp(32))
                addView(list)
            }, LayoutParams(-1, 0, 1f))
            target = list
        }
        when (section) {
            null -> {
                val warn = if (!homeOn) row(c.getString(R.string.home_button), c.getString(R.string.home_button_off)) {
                    open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "settings:a11y")
                } else null
                entries["home"] = row("Home screen  ›", "Apps, memory") { show("home") }
                entries["vpn"] = row("VPN  ›", "VPN configuration") { show("vpn") }
                entries["system"] = row("System  ›", "Home button, Fire TV settings") { show("system") }
                first = warn ?: entries["home"]
                warn?.let { removeView(it); addView(it, 1) }
            }
            "home" -> {
                first = toggle("Keep Watching", { HomePrefs.keepWatching }, { HomePrefs.keepWatching = it }, "Shown", "Hidden")
                toggle("Background embers", { HomePrefs.embers }, { HomePrefs.embers = it }, "On", "Off")
                lateinit var clockRow: View
                clockRow = row("Clock", clockLabel()) {
                    HomePrefs.clock = (HomePrefs.clock + 1) % 3
                    subtitle(clockRow, clockLabel()); homeChanged()
                }
                entries["hide"] = row("Hide apps  ›", "Choose what shows on Home") { show("hide") }
                entries["move"] = row("Move apps  ›", "Between Streaming and Apps") { show("move") }
                lateinit var mem: View
                mem = row(c.getString(R.string.free_memory), memSubtitle()) {
                    Cleaner.setOn(c, !Cleaner.isOn(c))
                    ((mem as LinearLayout).getChildAt(1) as TextView).text = memSubtitle()
                }
                row(c.getString(R.string.refresh_apps), c.getString(R.string.refresh_apps_sub)) { Apps.refresh(c) }
            }
            "hide", "move" -> {
                val hide = section == "hide"
                for (a in Categories.all(Apps.entries)) {
                    lateinit var r: View
                    r = row(a.label, appState(a.pkg, hide)) {
                        if (hide) HomePrefs.setHidden(a.pkg, a.pkg !in HomePrefs.hidden)
                        else HomePrefs.moveTo(a.pkg, !Categories.inApps(a.pkg))
                        subtitle(r, appState(a.pkg, hide)); homeChanged()
                    }
                    if (first == null) first = r
                }
            }
            "vpn" -> {
                first = row(c.getString(R.string.phone_setup), c.getString(R.string.phone_setup_sub)) { phoneSetup() }
                val w = app.embr.watch.Watch
                fun modeLabel() = if (w.manualVpn) "My VPN app: Switch countries manually" else "embr connects, using WireGuard files"
                fun appLabel() = if (w.settings.vpnApp == null) "None picked" else w.vpnAppName()
                lateinit var mode: View
                lateinit var pick: View
                mode = row("How the VPN works", modeLabel()) {
                    w.settings.vpnMode = if (w.manualVpn) "embr" else "app"
                    subtitle(mode, modeLabel())
                    pick.visibility = if (w.manualVpn) VISIBLE else GONE
                }
                pick = row("VPN app", appLabel()) {
                    val apps = w.vpnApps()
                    if (apps.isNotEmpty()) {
                        val i = apps.indexOfFirst { it.first == w.settings.vpnApp }
                        w.settings.vpnApp = apps[(i + 1) % apps.size].first
                    }
                    subtitle(pick, if (apps.isEmpty()) "No VPN apps installed" else appLabel())
                }
                pick.visibility = if (w.manualVpn) VISIBLE else GONE
            }
            "system" -> {
                first = row(
                    c.getString(R.string.home_button),
                    c.getString(if (homeOn) R.string.home_button_on else R.string.home_button_off),
                ) { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "settings:a11y") }
                row(c.getString(R.string.firetv_settings), c.getString(R.string.firetv_settings_sub)) {
                    open(Intent(Settings.ACTION_SETTINGS), "settings:system")
                }
                row("This Fire TV", app.embr.watch.LanServer.localIpv4() ?: "Not connected", null)
            }
        }
        target = this
        if (!scrolls) addView(View(c), LayoutParams(-1, 0, 1f))
        val version = c.packageManager.getPackageInfo(c.packageName, 0).versionName
        addView(LinearLayout(c).apply {
            orientation = VERTICAL
            gravity = Gravity.END
            addView(TextView(c).apply {
                text = "embr"
                typeface = Ui.bold(c)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
                letterSpacing = -0.03f
                includeFontPadding = false
                setTextColor(Ui.TEXT)
                addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
                    (v as TextView).paint.shader = android.graphics.LinearGradient(0f, 0f, (r - l).toFloat(), 0f,
                        Ui.FLAME, null, android.graphics.Shader.TileMode.CLAMP)
                }
            })
            addView(TextView(c).apply {
                text = version
                setTextColor(Ui.TEXT_DIM)
                alpha = 0.6f
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Ui.medium(c)
            })
        }, LayoutParams(-2, -2).apply { gravity = Gravity.END; marginEnd = c.dp(8) })
    }

    private fun show(s: String?) {
        val from = section
        section = s
        refresh()
        val back = s == null || (s == "home" && (from == "hide" || from == "move"))
        ((if (back) entries[from] else null) ?: first)?.requestFocus()
    }

    /** Back inside a sub-menu goes up to the main list; true when it did. */
    fun onBack(): Boolean {
        if (section == null) return false
        show(if (section == "hide" || section == "move") "home" else null)
        return true
    }

    /** Opening Settings always starts at the main list. */
    fun reset() { section = null }

    private fun clockLabel() = when (HomePrefs.clock) { 1 -> "12-hour"; 2 -> "Hidden"; else -> "24-hour" }

    private fun appState(pkg: String, hide: Boolean) =
        if (hide) (if (pkg in HomePrefs.hidden) "Hidden" else "Shown") else (if (Categories.inApps(pkg)) "In Apps" else "In Streaming")

    private fun subtitle(r: View, text: String) { ((r as LinearLayout).getChildAt(1) as TextView).text = text }

    private fun toggle(title: String, get: () -> Boolean, set: (Boolean) -> Unit, on: String, off: String): View {
        lateinit var r: View
        r = row(title, if (get()) on else off) {
            set(!get()); subtitle(r, if (get()) on else off); homeChanged()
        }
        return r
    }

    private fun memSubtitle() = context.getString(if (Cleaner.isOn(context)) R.string.free_memory_on else R.string.free_memory_off)

    fun focusFirst() = first?.requestFocus()

    private fun homeButtonOn(): Boolean {
        val me = ComponentName(context, HomeKeyService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private fun row(title: String, subtitle: String, onClick: (() -> Unit)?): View {
        val r = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = onClick != null
            setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
            val bg = GradientDrawable().apply {
                cornerRadius = context.dp(14).toFloat()
                setColor(0x1FFFFFFF)
                alpha = 0
            }
            background = bg
            val titleView = TextView(context).apply {
                text = title
                setTextColor(Ui.TEXT_DIM)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                typeface = Ui.medium(context)
            }
            addView(titleView)
            addView(TextView(context).apply {
                text = subtitle
                setTextColor(Ui.TEXT_DIM)
                alpha = 0.75f
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Ui.medium(context)
            })
            setOnFocusChangeListener { _, has ->
                bg.alpha = if (has) 255 else 0
                titleView.setTextColor(if (has) Ui.TEXT else Ui.TEXT_DIM)
            }
            onClick?.let { c -> setOnClickListener { c() } }
        }
        target.addView(r, LayoutParams(-1, -2).apply { bottomMargin = context.dp(6) })
        return r
    }
}
