package app.embr.watch

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** One game or event: who's playing, when, and the score once it's on. */
data class SportsMatch(
    val id: String,
    val title: String,
    val home: String,
    val away: String,
    val homeLogo: String?,
    val awayLogo: String?,
    val start: Long,
    /** "pre", "in" (live) or "post". */
    val state: String,
    val detail: String,
    val homeScore: String?,
    val awayScore: String?,
    val league: String,
    val leagueSlug: String,
    val venue: String?,
    /** US broadcasters ESPN lists, for games in the next few days. */
    val usBroadcasts: List<String>,
) {
    val live get() = state == "in"
}

/** Sports search from ESPN's public data. */
object Sports {
    private class League(val path: String, val name: String, vararg val words: String)

    private val LEAGUES = listOf(
        League("soccer/eng.1", "Premier League", "epl", "premier league", "english premier league", "prem", "the prem"),
        League("soccer/uefa.champions", "Champions League", "champions league", "ucl"),
        League("soccer/esp.1", "LaLiga", "la liga", "laliga"),
        League("soccer/ita.1", "Serie A", "serie a"),
        League("soccer/ger.1", "Bundesliga", "bundesliga"),
        League("soccer/fra.1", "Ligue 1", "ligue 1"),
        League("soccer/aus.1", "A-League Men", "a-league", "a league", "aleague"),
        League("soccer/usa.1", "MLS", "mls"),
        League("basketball/nba", "NBA", "nba", "basketball"),
        League("football/nfl", "NFL", "nfl", "american football"),
        League("hockey/nhl", "NHL", "nhl", "hockey", "ice hockey"),
        League("baseball/mlb", "MLB", "mlb", "baseball"),
        League("mma/ufc", "UFC", "ufc", "mma"),
        League("australian-football/afl", "AFL", "afl", "aussie rules"),
        League("racing/f1", "Formula 1", "f1", "formula 1", "formula one"),
    )

    /** Live and upcoming games for [query], soonest first; empty when it isn't a team, league or sport. */
    fun search(query: String): List<SportsMatch> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.length < 2) return emptyList()
        LEAGUES.firstOrNull { l -> l.words.any { it == q } }?.let { return league(it) }
        return team(q)
    }

    private fun league(l: League): List<SportsMatch> =
        events(board(l.path, 10), l.name, l.path.substringAfter('/'))

    /** The league's scoreboard from yesterday through [days] ahead, one day per request. */
    private fun board(path: String, days: Int): JSONArray {
        val f = SimpleDateFormat("yyyyMMdd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val now = System.currentTimeMillis()
        val out = JSONArray()
        val seen = HashSet<String>()
        val pages = arrayOfNulls<JSONArray>(days + 2)
        (0..days + 1).map { i ->
            Thread { pages[i] = get("https://site.api.espn.com/apis/site/v2/sports/$path/scoreboard?limit=100&dates=" + f.format(now + (i - 1) * DAY))?.optJSONArray("events") }.apply { start() }
        }.forEach { it.join() }
        for (p in pages) if (p != null) for (i in 0 until p.length()) p.optJSONObject(i)?.let { if (seen.add(it.optString("id"))) out.put(it) }
        return out
    }

    private fun team(q: String): List<SportsMatch> {
        val found = get("https://site.web.api.espn.com/apis/common/v3/search?limit=10&query=" + URLEncoder.encode(q, "UTF-8"))
            ?.optJSONArray("items") ?: return emptyList()
        val teams = (0 until found.length()).map { found.getJSONObject(it) }
            .filter { it.optString("type") == "team" && it.optString("defaultLeagueSlug").isNotEmpty() && it.optString("sport").isNotEmpty() }
        val known = LEAGUES.map { it.path.substringAfter('/') }
        val t = teams.firstOrNull { it.optString("defaultLeagueSlug") in known } ?: teams.firstOrNull() ?: return emptyList()
        val id = t.optString("uid").substringAfterLast("t:")
        val sport = t.optString("sport"); val slug = t.optString("defaultLeagueSlug")
        val name = LEAGUES.firstOrNull { it.path == "$sport/$slug" }?.name ?: ""
        val json = get("https://site.api.espn.com/apis/site/v2/sports/$sport/$slug/teams/$id/schedule?fixture=true")
            ?: get("https://site.api.espn.com/apis/site/v2/sports/$sport/$slug/teams/$id/schedule") ?: return emptyList()
        var list = events(json.optJSONArray("events"), name, slug)
        val near = list.filter { it.start < System.currentTimeMillis() + 7 * DAY }
        if (near.isNotEmpty()) {
            val tv = events(board("$sport/$slug", 6), name, slug).associate { it.id to it.usBroadcasts }
            list = list.map { m -> tv[m.id]?.takeIf { it.isNotEmpty() }?.let { m.copy(usBroadcasts = it) } ?: m }
        }
        return list
    }

    private fun events(arr: JSONArray?, leagueName: String, slug: String): List<SportsMatch> {
        if (arr == null) return emptyList()
        val now = System.currentTimeMillis()
        val out = ArrayList<SportsMatch>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val start = parse(e.optString("date")) ?: continue
            val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val status = comp.optJSONObject("status") ?: e.optJSONObject("status")
            val type = status?.optJSONObject("type")
            val state = type?.optString("state") ?: "pre"
            if (state == "post" || start < now - 5 * HOUR || start > now + 30 * DAY) continue
            val cs = comp.optJSONArray("competitors")
            fun side(which: String): JSONObject? = cs?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("homeAway") == which } }
                ?: cs?.optJSONObject(if (which == "home") 0 else 1)
            val h = side("home"); val a = side("away")
            fun nameOf(c: JSONObject?) = c?.optJSONObject("team")?.optString("displayName")?.takeIf { it.isNotEmpty() }
                ?: c?.optJSONObject("athlete")?.optString("displayName") ?: ""
            fun logoOf(c: JSONObject?): String? {
                val t = c?.optJSONObject("team") ?: return null
                return t.optString("logo").takeIf { it.isNotEmpty() } ?: t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")
            }
            fun scoreOf(c: JSONObject?): String? = when (val s = c?.opt("score")) {
                is JSONObject -> s.optString("displayValue").takeIf { it.isNotEmpty() }
                is String -> s.takeIf { it.isNotEmpty() }
                else -> null
            }
            val tv = comp.optJSONArray("geoBroadcasts")?.let { g ->
                (0 until g.length()).mapNotNull { g.optJSONObject(it) }
                    .filter { it.optJSONObject("market")?.optString("type")?.equals("National", true) != false }
                    .mapNotNull { it.optJSONObject("media")?.optString("shortName")?.takeIf { n -> n.isNotEmpty() } }
                    .distinct()
            } ?: emptyList()
            val home = nameOf(h); val away = nameOf(a)
            out += SportsMatch(
                id = e.optString("id"),
                title = if (home.isNotEmpty() && away.isNotEmpty() && slug != "ufc" && slug != "f1") "$home v $away" else e.optString("name"),
                home = home, away = away, homeLogo = logoOf(h), awayLogo = logoOf(a),
                start = start, state = state, detail = type?.optString("shortDetail") ?: "",
                homeScore = scoreOf(h), awayScore = scoreOf(a),
                league = leagueName.ifEmpty { e.optJSONObject("league")?.optString("name") ?: "" }, leagueSlug = slug,
                venue = comp.optJSONObject("venue")?.optString("fullName")?.takeIf { it.isNotEmpty() },
                usBroadcasts = tv,
            )
        }
        return out.sortedBy { it.start }.take(12)
    }

    /** A way to watch: [service] in [country]; matched to an installed app by name. */
    data class Option(val service: String, val country: String, val appWords: List<String>)

    private fun o(service: String, cc: String, vararg words: String) = Option(service, cc, words.toList().ifEmpty { listOf(service.lowercase(Locale.ROOT)) })

    /** Who shows each league, by country. */
    private val RIGHTS: Map<String, List<Option>> = mapOf(
        "eng.1" to listOf(o("Stan Sport", "AU", "stan"), o("Peacock", "US"), o("HBO Max", "MX", "max", "hbo"), o("NOW", "GB", "now"),
            o("Fubo", "CA", "fubo"), o("Sky Sport Now", "NZ", "sky sport")),
        "uefa.champions" to listOf(o("Stan Sport", "AU", "stan"), o("Paramount+", "US", "paramount"), o("HBO Max", "MX", "max", "hbo"),
            o("DAZN", "CA", "dazn"), o("Prime Video", "GB", "prime video")),
        "esp.1" to listOf(o("beIN Sports", "AU", "bein"), o("ESPN", "US", "espn"), o("Premier Sports", "GB", "premier sports"), o("Sky Sport", "MX", "sky")),
        "ita.1" to listOf(o("Paramount+", "AU", "paramount"), o("Paramount+", "US", "paramount"), o("DAZN", "CA", "dazn")),
        "ger.1" to listOf(o("beIN Sports", "AU", "bein"), o("ESPN", "US", "espn"), o("Sky Sport", "GB", "sky")),
        "fra.1" to listOf(o("beIN Sports", "AU", "bein"), o("beIN Sports", "US", "bein")),
        "aus.1" to listOf(o("Paramount+", "AU", "paramount"), o("10", "AU", "10")),
        "usa.1" to listOf(o("Apple TV", "AU", "apple tv"), o("Apple TV", "US", "apple tv")),
        "nba" to listOf(o("Kayo", "AU", "kayo"), o("Prime Video", "US", "prime video"), o("NBA League Pass", "GB", "nba")),
        "nfl" to listOf(o("Kayo", "AU", "kayo"), o("DAZN", "AU", "dazn"), o("NFL+", "US", "nfl")),
        "nhl" to listOf(o("Kayo", "AU", "kayo"), o("ESPN", "US", "espn")),
        "mlb" to listOf(o("Kayo", "AU", "kayo"), o("MLB.TV", "US", "mlb")),
        "ufc" to listOf(o("Kayo", "AU", "kayo"), o("Paramount+", "US", "paramount"), o("TNT Sports", "GB", "tnt", "discovery")),
        "afl" to listOf(o("Kayo", "AU", "kayo"), o("7plus", "AU", "7plus")),
        "f1" to listOf(o("Kayo", "AU", "kayo"), o("F1 TV", "AU", "f1 tv"), o("Apple TV", "US", "apple tv"), o("Sky Sports F1", "GB", "sky")),
    )

    /** Where each service's app lands for sport; {team} and {league} are filled in. */
    private val LINKS = mapOf(
        "Stan Sport" to "https://play.stan.com.au/sport",
        "HBO Max" to "https://play.hbomax.com/search?q={match}",
        "Kayo" to "https://open.kayosports.com.au/",
    )

    /** A deep link into [o]'s app for [m], when embr knows one. */
    fun link(o: Option, m: SportsMatch): String? = LINKS[o.service]
        ?.replace("{team}", android.net.Uri.encode(m.home.ifEmpty { m.league }))
        ?.replace("{match}", android.net.Uri.encode(if (m.home.isNotEmpty() && m.away.isNotEmpty()) "${m.home} ${m.away}" else m.title))
        ?.replace("{league}", android.net.Uri.encode(m.league))

    /** The main broadcast language in [cc], for sorting services by commentary. */
    fun language(cc: String): String? = when (cc) {
        "US", "GB", "CA", "AU", "NZ", "IE" -> "en"
        "MX", "ES", "AR", "CO", "CL", "PE", "EC", "PA" -> "es"
        "BR", "PT" -> "pt"
        "FR" -> "fr"
        "DE", "AT", "CH" -> "de"
        "IT" -> "it"
        "JP" -> "ja"
        else -> null
    }

    /** Every way to watch [m] that embr knows of, in any country. */
    fun whereToWatch(m: SportsMatch): List<Option> {
        val out = ArrayList(RIGHTS[m.leagueSlug] ?: emptyList())
        for (b in m.usBroadcasts) out += o(b, "US", b.lowercase(Locale.ROOT).removeSuffix("+").trim())
        return out.distinctBy { it.service.lowercase(Locale.ROOT) + it.country }
    }

    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    private fun parse(s: String): Long? = listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'").firstNotNullOfOrNull {
        runCatching { SimpleDateFormat(it, Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)?.time }.getOrNull()
    }

    private fun get(url: String): JSONObject? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "embr")
        try { if (c.responseCode == 200) JSONObject(c.inputStream.bufferedReader().readText()) else null } finally { c.disconnect() }
    }.getOrNull()

    /** "LIVE · 2-1 · 67'", "Today 2:00 am", "Sat 20 Dec, 4:30 am". */
    fun whenLabel(m: SportsMatch, twelveHour: Boolean): String {
        if (m.live) return "LIVE" + (if (m.homeScore != null && m.awayScore != null) "  ·  ${m.homeScore}-${m.awayScore}" else "") +
            (m.detail.takeIf { it.isNotEmpty() }?.let { "  ·  $it" } ?: "")
        val time = SimpleDateFormat(if (twelveHour) "h:mm a" else "HH:mm", Locale.getDefault()).format(m.start).lowercase(Locale.getDefault())
        val c = Calendar.getInstance(); val today = c.get(Calendar.DAY_OF_YEAR); val year = c.get(Calendar.YEAR)
        c.timeInMillis = m.start
        val day = c.get(Calendar.DAY_OF_YEAR); val sameYear = c.get(Calendar.YEAR) == year
        return when {
            sameYear && day == today -> "Today $time"
            sameYear && day == today + 1 -> "Tomorrow $time"
            else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(m.start) + ", $time"
        }
    }
}
