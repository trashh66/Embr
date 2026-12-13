package app.embr

/** Default rows until categories are editable (phone page). */
object Categories {
    data class Row(val title: String, val apps: List<AppEntry>)

    private val SPORT = setOf(
        "au.com.streamotion.ctv.kayo",
        "com.neulion.firetv.ufc.android.amazon",
        "com.nbaimd.gametime.nba2011.amazon",
        "com.bamnetworks.mobile.android.gameday.atbat",
        "com.redbull.rbtv",
    )

    private val TOOLS = setOf(
        "com.esaba.downloader",
        "ch.protonvpn.android",
        "com.valvesoftware.steamlink",
        "com.neilturner.aerialviews",
        "com.firevisuals.app",
        "com.spocky.projengmenu",
        "io.github.toolicious.homeonfire",
        "com.wolf.tn",
        "com.wolf.tnh",
        "app.anyware",
        "com.amazon.venezia",
        "com.spotify.tv.android",
    )

    /** Never shown: Fire OS pieces that must stay installed, and embr itself. */
    private val HIDDEN = setOf(
        "app.embr",
        "com.amazon.tv.launcher",
        "com.amazon.ftv.profilepicker",
        "com.amazon.ftv.screensaver",
        "com.android.providers.downloads.ui",
        "com.amazon.ssm",
        "com.amazon.vizzini.ftvcds",
        "com.amazon.hedwig",
        "com.amazon.firetv.troubleshooting",
        "com.neilturner.aerialviews",
        "com.esaba.downloader",
        "io.github.toolicious.homeonfire",
    )

    /** Streaming apps that lead the first row, in this order; the rest follow alphabetically. */
    private val FIRST = listOf(
        "com.netflix.ninja",
        "com.disney.disneyplus",
        "au.com.stan.and",
        "au.com.streamotion.ctv.binge",
        "com.amazon.avod",
        "com.amazon.firetv.youtube",
        "com.apple.atve.amazon.appletv",
        "com.hbo.hbonow",
        "com.spotify.tv.android",
    )

    /** Whether [pkg] sits in the Apps row (embr's default, or where you moved it). */
    fun inApps(pkg: String) = pkg in HomePrefs.toApps || (pkg in TOOLS && pkg !in HomePrefs.toStreaming)

    /** Every app you could see on Home, by name, for the hide and move lists. */
    fun all(apps: List<AppEntry>) = apps.filter { it.pkg !in HIDDEN }.sortedBy { it.label.lowercase() }

    fun rows(apps: List<AppEntry>): List<Row> {
        val yours = HomePrefs.hidden
        val sorted = apps.filter { it.pkg !in HIDDEN && it.pkg !in yours }.sortedWith(
            compareBy<AppEntry>({ FIRST.indexOf(it.pkg).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.label.lowercase() })
        )
        val streaming = sorted.filter { !inApps(it.pkg) }
            .sortedByDescending { Recents.lastUsed(it.pkg) }
        return listOf(
            Row("Streaming", streaming),
            Row("Apps", sorted.filter { inApps(it.pkg) }),
        ).filter { it.apps.isNotEmpty() }
    }
}

/** When each app was last in front, so the Streaming row leads with what you watch. */
object Recents {
    private var prefs: android.content.SharedPreferences? = null
    private val times = HashMap<String, Long>()

    /** Bumped when the order may have changed; HomeView rebuilds its rows when it sees a new value. */
    @Volatile var version = 0
        private set

    fun init(c: android.content.Context) {
        if (prefs != null) return
        val p = c.applicationContext.getSharedPreferences("recents", 0)
        prefs = p
        for ((k, v) in p.all) if (v is Long) times[k] = v
    }

    fun lastUsed(pkg: String): Long = times[pkg] ?: 0L

    fun used(c: android.content.Context, pkg: String) {
        init(c)
        val wasFirst = times.maxByOrNull { it.value }?.key == pkg
        val now = System.currentTimeMillis()
        times[pkg] = now
        prefs?.edit()?.putLong(pkg, now)?.apply()
        if (!wasFirst) version++
    }
}
