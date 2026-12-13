package app.embr.watch

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.util.Log
import app.anyware.core.grouping.AvailabilityGrouper
import app.anyware.core.grouping.Groups
import app.anyware.core.grouping.GroupingInput
import app.anyware.core.model.Offer
import app.anyware.core.model.OfferType
import app.anyware.core.model.MediaType
import app.anyware.core.model.TitleRef
import app.anyware.core.net.IpGeoClient
import app.anyware.core.net.JustWatchClient
import app.anyware.core.net.TmdbClient
import app.anyware.core.net.WikidataClient
import app.anyware.core.peers.ConfigSelector
import app.anyware.core.services.DeepLinkCandidate
import app.anyware.core.services.ServiceRegistry
import app.anyware.core.services.StreamingService
import app.anyware.core.vpn.ConfigCountry
import app.anyware.launcher.InstalledApps
import app.anyware.launcher.LaunchResult
import app.anyware.launcher.PlaybackLauncher
import app.anyware.vpn.ConfigEntry
import app.anyware.vpn.ConfigStore
import app.anyware.vpn.VpnState
import app.anyware.vpn.WireGuardVpnController
import app.embr.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** AnyWare's settings, kept in embr. */
class WatchSettings(context: Context) {
    private val prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE)

    var tmdbKey: String?
        get() = savedTmdbKey ?: BuildConfig.TMDB_KEY.ifBlank { null }
        set(v) = prefs.edit().putString("tmdbKey", v?.trim()).apply()
    private val savedTmdbKey: String? get() = prefs.getString("tmdbKey", null)?.ifBlank { null }

    /** "saved", "built in" or "not set". */
    val tmdbKeySource: String
        get() = when {
            savedTmdbKey != null -> "saved"
            BuildConfig.TMDB_KEY.isNotBlank() -> "built in"
            else -> "not set"
        }

    var homeCountry: String?
        get() = prefs.getString("homeCountry", null)?.ifBlank { null }
        set(v) = prefs.edit().putString("homeCountry", v?.trim()?.uppercase()).apply()

    var audioLang: String
        get() = prefs.getString("audioLang", "en") ?: "en"
        set(v) = prefs.edit().putString("audioLang", v.trim().lowercase()).apply()

    /** Fixed: the VPN turns off after 10 minutes with no remote presses and nothing playing. */
    val vpnTimerMinutes: Int get() = 10


    /** "embr": embr runs WireGuard itself. */
    var vpnMode: String
        get() = prefs.getString("vpnMode", "embr") ?: "embr"
        set(v) = prefs.edit().putString("vpnMode", v).apply()

    /** Your VPN app, for manual mode. */
    var vpnApp: String?
        get() = prefs.getString("vpnApp", null)
        set(v) = prefs.edit().putString("vpnApp", v).apply()

    val deviceId: String
        get() = prefs.getString("deviceId", null)
            ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString("deviceId", it).apply() }

    companion object {
        val VPN_TIMER_CHOICES = listOf(60, 120, 240, 480, 0)
    }
}

/** Something you watched through embr: feeds "Jump back in", which reconnects the same server. */
@Serializable
data class Watched(
    val title: TitleRef,
    val serviceId: String,
    val country: String,
    val configId: String? = null,
    val at: Long,
)

enum class LaunchPhase { Connecting, Loading, Ready, Failed }

/** The "connect → find the title → open" sequence shown after picking a way to watch. */
data class LaunchSeq(
    val title: TitleRef,
    val service: String,
    val from: String?,
    val to: String,
    val viaVpn: Boolean,
    val phase: LaunchPhase,
    val lines: List<String> = emptyList(),
    val error: String? = null,
)

data class Detail(
    val title: TitleRef,
    val loading: Boolean = true,
    val error: String? = null,
    val offers: List<Offer> = emptyList(),
    val serviceIds: Map<String, String> = emptyMap(),
    val groups: Groups? = null,
)

/** AnyWare, built into embr: finds where a title streams, switches the WireGuard VPN to that country and opens the app on the title. */
object Watch : LanHandler {
    private const val TAG = "EmbrWatch"

    private lateinit var app: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    lateinit var settings: WatchSettings private set
    val configs by lazy { ConfigStore(app) }
    val vpn by lazy { WireGuardVpnController(app, configs) }
    val tmdb by lazy { TmdbClient { settings.tmdbKey } }
    val peers by lazy { PeerHub(app, settings.deviceId, configs, vpn).also { it.start() } }
    val report by lazy { ReportStore(app) }
    private val wikidata by lazy { WikidataClient() }
    private val justWatch by lazy { JustWatchClient() }
    private val ipGeo by lazy { IpGeoClient() }
    private val installedApps by lazy { InstalledApps(app) }
    private val launcher by lazy { PlaybackLauncher(app) }
    private val json = Json { ignoreUnknownKeys = true }

    private val listeners = LinkedHashSet<() -> Unit>()
    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private fun changed() = listeners.toList().forEach { it() }

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        settings = WatchSettings(app)
    }

    var exitInfo: String? = null; private set

    val pia by lazy { PiaProvider(app, configs) }
    private var piaCountries: Set<String> = emptySet()
    /** In manual mode: the country your own VPN app (or none) puts this TV in, last time embr looked. */
    var currentCountry: String? = null; private set
    val manualVpn: Boolean get() = settings.vpnMode == "app"
    var importStatus: String? = null; private set

    /** Countries embr can watch from: every one in manual mode, else those with configs or PIA servers. */
    fun vpnCountries(): Set<String> =
        if (manualVpn) java.util.Locale.getISOCountries().toSet() else configs.countries() + piaCountries

    /** Where this TV is now: your VPN app's country in manual mode, else home. */
    fun hereCountry(): String = (if (manualVpn) currentCountry else null) ?: settings.homeCountry ?: "US"

    suspend fun refreshCurrentCountry(): String? {
        currentCountry = runCatching { ipGeo.lookup().countryCode }.getOrNull() ?: currentCountry
        return currentCountry
    }

    /** Servers for [country]: PIA ones are made fresh just before connecting. */
    private suspend fun serversFor(country: String): List<ConfigEntry> {
        if (country in piaCountries) runCatching { pia.prepare(country) }.onFailure { report.add("pia", "PIA keys failed $country", mapOf("error" to (it.message ?: ""))) }
        return configs.forCountry(country)
    }

    /** Your VPN app's name, for "Switch NordVPN to Japan". */
    fun vpnAppName(): String = settings.vpnApp?.let { pkg ->
        runCatching { app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
    } ?: "your VPN app"

    /** Installed VPN apps, for picking one in manual mode. */
    fun vpnApps(): List<Pair<String, String>> {
        val pm = app.packageManager
        return pm.getInstalledPackages(android.content.pm.PackageManager.GET_SERVICES).filter { p ->
            p.packageName != app.packageName && p.services?.any { it.permission == android.Manifest.permission.BIND_VPN_SERVICE } == true
        }.map { it.packageName to (it.applicationInfo?.let { a -> pm.getApplicationLabel(a).toString() } ?: it.packageName) }.sortedBy { it.second.lowercase() }
    }

    private fun openVpnApp() {
        val pkg = settings.vpnApp ?: return
        val i = app.packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: app.packageManager.getLaunchIntentForPackage(pkg) ?: return
        runCatching { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Manual mode: shows "switch your VPN app" and opens it, or returns true when the TV is already in [country]. */
    private suspend fun manualReady(country: String, show: suspend (String) -> Unit, fail: (String) -> Unit): Boolean {
        show("Checking where your VPN has you")
        val now = refreshCurrentCountry()
        if (now == country) { show("You're in ${countryName(country)}"); return true }
        val app = vpnAppName()
        show("Switch $app to ${countryName(country)}")
        delay(2200)
        fail("Switch $app to ${countryName(country)}, then come back and pick this again.")
        if (settings.vpnApp != null) { openVpnApp(); delay(800); launchSeq = null; changed() }
        return false
    }
    var installed: Map<String, String> = emptyMap(); private set
    var vpnBusy = false; private set
    private var vpnWatch: Job? = null

    /** Starts what the UI needs to show VPN status; cheap, no network unless home country is unknown. */
    fun start() {
        if (vpnWatch != null) return
        vpnWatch = scope.launch { vpn.state.collect { changed() } }
        if (configs.list().isNotEmpty()) peers
        scope.launch(Dispatchers.IO) {
            installed = installedApps.installedServices()
            piaCountries = pia.countries()
            if (manualVpn) refreshCurrentCountry()
            if (settings.homeCountry == null) runCatching { ipGeo.lookup() }.onSuccess {
                if (vpn.state.value !is VpnState.On) settings.homeCountry = it.countryCode
            }
            launch(Dispatchers.Main) { changed() }
        }
    }

    val vpnState: VpnState get() = vpn.state.value

    /** Short label for the VPN chip. */
    fun chipLabel(): String = if (manualVpn) currentCountry ?: "Home" else when (val s = vpnState) {
        is VpnState.On -> s.entry.country
        is VpnState.Switching -> s.country + "…"
        else -> "Home"
    }

    /** Set by HomeActivity: shows Android's VPN consent dialog. */
    var permissionHost: ((Intent) -> Unit)? = null
    private var permissionResult: CompletableDeferred<Boolean>? = null

    fun onPermissionResult(granted: Boolean) { permissionResult?.complete(granted) }

    private suspend fun ensureVpnPermission(): Boolean {
        val intent = vpn.permissionIntent() ?: return true
        val host = permissionHost ?: return false
        val d = CompletableDeferred<Boolean>()
        permissionResult = d
        host(intent)
        return d.await() && vpn.permissionIntent() == null
    }

    private suspend fun connectAndVerify(entry: ConfigEntry, lab: String): Boolean {
        val t0 = System.currentTimeMillis()
        val timing = try { vpn.connect(entry) } catch (e: Exception) {
            report.add(lab, "Connect failed ${entry.country}", mapOf("file" to entry.fileName, "error" to (e.message ?: "")))
            return false
        }
        TunnelKeepAliveService.start(app, entry.country)
        var geo = runCatching { ipGeo.lookup() }
        if (geo.getOrNull()?.countryCode != entry.country) { delay(1500); geo = runCatching { ipGeo.lookup() } }
        val g = geo.getOrNull()
        val ok = g?.countryCode == entry.country
        exitInfo = g?.let { "${it.countryCode} · ${it.city ?: "?"}" } ?: "exit check failed"
        report.add(lab, (if (ok) "Connected " else "Exit mismatch ") + entry.country, mapOf(
            "file" to entry.fileName, "upMs" to timing.upMs.toString(),
            "handshakeMs" to (timing.handshakeMs?.toString() ?: "none"),
            "verifiedMs" to (System.currentTimeMillis() - t0).toString(), "exit" to (g?.countryCode ?: "?"),
        ))
        changed()
        return ok
    }

    fun connect(entry: ConfigEntry) = scope.launch {
        if (vpnBusy) return@launch
        vpnBusy = true; changed()
        try { if (ensureVpnPermission()) connectAndVerify(entry, "vpn") } finally { vpnBusy = false; changed() }
    }

    /** Connects the first working server for [country]. */
    fun connectCountry(country: String) = scope.launch {
        if (vpnBusy) return@launch
        vpnBusy = true; changed()
        try {
            if (!ensureVpnPermission()) return@launch
            for (e in serversFor(country)) if (connectAndVerify(e, "vpn")) break
        } finally { vpnBusy = false; changed() }
    }

    fun disconnect() = scope.launch {
        vpn.disconnect()
        TunnelKeepAliveService.stop(app)
        exitInfo = null
        changed()
    }


    fun deleteConfig(e: ConfigEntry) { configs.delete(e.id); changed() }

    var query = ""
    var results: List<TitleRef> = emptyList(); private set
    /** Live and upcoming games matching the search. */
    var sports: List<SportsMatch> = emptyList(); private set
    private var sportsJob: kotlinx.coroutines.Job? = null
    /** The game open in [SportsPage]. */
    var match: SportsMatch? = null
    var searchBusy = false; private set
    var searchError: String? = null; private set
    var detail: Detail? = null; private set
    private var lastSearched: String? = null
    private var searchJob: Job? = null

    fun search(q: String) {
        val text = q.trim()
        query = q
        if (text.isEmpty() || text == lastSearched) return
        sportsJob?.cancel()
        sportsJob = scope.launch {
            val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Sports.search(text) }.onFailure { android.util.Log.w("EmbrSports", "search failed", it) }.getOrDefault(emptyList()) }
            sports = found; changed()
        }
        if (settings.tmdbKey == null) { searchError = "Search needs a TMDB key: add it from Phone setup."; changed(); return }
        lastSearched = text
        searchJob?.cancel()
        searchJob = scope.launch {
            searchBusy = true; searchError = null; changed()
            runCatching { tmdb.search(text) }
                .onSuccess { r -> results = r.sortedBy { it.posterPath == null }; if (r.isEmpty()) searchError = "Nothing found for \"$text\"" }
                .onFailure { searchError = it.message }
            searchBusy = false; changed()
        }
    }

    fun openDetail(t: TitleRef) {
        detail = Detail(t)
        changed()
        scope.launch { loadDetail(t) }
    }

    fun closeDetail() { detail = null; changed() }

    private suspend fun loadDetail(t: TitleRef) {
        val offers = runCatching { tmdb.watchProviders(t) }
        if (offers.isFailure) { detail = Detail(t, false, offers.exceptionOrNull()?.message); changed(); return }
        val ids = runCatching { ServiceRegistry.serviceIds(wikidata.externalIds(t)) }.getOrDefault(emptyMap())
        val groups = AvailabilityGrouper.group(GroupingInput(
            offers = offers.getOrThrow(),
            installedServices = installed.keys,
            homeCountry = if (manualVpn) refreshCurrentCountry() ?: settings.homeCountry ?: "US" else settings.homeCountry ?: "US",
            vpnCountries = vpnCountries(),
            deepLinkServices = ids.keys,
            preferredAudioLang = settings.audioLang,
            failures = failures,
        ))
        if (detail?.title == t) { detail = Detail(t, false, null, offers.getOrThrow(), ids, groups); changed() }
    }

    /** Opens the Appstore searching for [name], for a service embr knows only by name. */
    fun searchStore(name: String) {
        runCatching {
            app.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("amzn://apps/android?s=" + android.net.Uri.encode(name)))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun openStore(offer: Offer) {
        val pkg = offer.serviceId?.let(ServiceRegistry::byId)?.packages?.first() ?: return
        launcher.openStorePage(pkg)
    }

    var launchSeq: LaunchSeq? = null; private set
    private var launchJob: Job? = null
    private val failures = mutableMapOf<Pair<String, String>, Int>()

    fun cancelLaunch() { launchJob?.cancel(); launchJob = null; launchSeq = null; changed() }

    fun play(offer: Offer) {
        if (launchJob?.isActive == true) return
        val d = detail ?: return
        launchJob = scope.launch { runPlay(d, offer, preferConfig = null) }
    }

    /** Opens a game in [pkg] the same way as a title. */
    fun playSport(m: SportsMatch, service: String, pkg: String, country: String, open: () -> Unit) {
        if (launchJob?.isActive == true) return
        launchJob = scope.launch {
            val title = TitleRef(m.id.hashCode(), MediaType.MOVIE, m.title)
            val home = settings.homeCountry
            val viaVpn = country != home
            var seq = LaunchSeq(title, service, home, country, viaVpn, if (viaVpn) LaunchPhase.Connecting else LaunchPhase.Loading)
            launchSeq = seq; changed()
            suspend fun line(s: String) { seq = seq.copy(lines = seq.lines + s); launchSeq = seq; changed(); delay(200) }
            fun fail(msg: String) { seq = seq.copy(phase = LaunchPhase.Failed, error = msg); launchSeq = seq; changed() }
            delay(350)
            if (manualVpn) {
                if (!manualReady(country, { line(it) }, { fail(it) })) return@launch
            } else if (viaVpn) {
                line("Route  ${home ?: "??"} → $country  ${countryName(country)}")
                if (!ensureVpnPermission()) return@launch fail("The VPN permission wasn't given.")
                val current = (vpnState as? VpnState.On)?.entry
                if (current?.country == country) line("Tunnel already up  ${exitInfo ?: country}")
                else {
                    line("Closing $service so it sees the new country")
                    runCatching { app.getSystemService(ActivityManager::class.java).killBackgroundProcesses(pkg) }
                    var ok = false
                    for (e in serversFor(country)) {
                        line("WireGuard  ${e.fileName.removeSuffix(".conf")}")
                        if (connectAndVerify(e, "sport-vpn")) { ok = true; break }
                        line("No answer, trying the next server")
                    }
                    if (!ok) return@launch fail("Couldn't reach a ${countryName(country)} server. Add another $country config in Settings › VPN › VPN configuration.")
                    line("Connected  exit ${exitInfo ?: country}")
                }
            } else if (vpnState is VpnState.On) {
                line("VPN off, using your own country")
                vpn.disconnect(); TunnelKeepAliveService.stop(app); exitInfo = null
            }
            seq = seq.copy(phase = LaunchPhase.Loading); launchSeq = seq; changed()
            line("Opening $service")
            seq = seq.copy(phase = LaunchPhase.Ready); launchSeq = seq; changed()
            delay(1250)
            runCatching { open() }.onFailure { return@launch fail("Couldn't open $service") }
            delay(1200)
            launchSeq = null; changed()
        }
    }

    /** Opens something from "Jump back in", on the same server as last time when there is one. */
    fun resume(w: Watched) {
        if (launchJob?.isActive == true) return
        launchJob = scope.launch {
            detail = Detail(w.title, loading = false)
            val ids = runCatching { ServiceRegistry.serviceIds(wikidata.externalIds(w.title)) }.getOrDefault(emptyMap())
            detail = Detail(w.title, false, null, emptyList(), ids)
            val service = ServiceRegistry.byId(w.serviceId) ?: return@launch
            runPlay(detail!!, Offer(w.country, 0, service.displayName, OfferType.FLATRATE, w.serviceId), w.configId)
        }
    }

    private suspend fun runPlay(d: Detail, offer: Offer, preferConfig: String?) {
        val service = offer.serviceId?.let(ServiceRegistry::byId) ?: return
        val pkg = installed[service.id]
            ?: kotlinx.coroutines.withContext(Dispatchers.IO) { installedApps.installedServices() }.also { installed = it }[service.id]
            ?: return
        val country = offer.country
        val home = settings.homeCountry
        val viaVpn = country != home
        var seq = LaunchSeq(d.title, service.displayName, home, country, viaVpn, if (viaVpn) LaunchPhase.Connecting else LaunchPhase.Loading)
        launchSeq = seq; changed()
        suspend fun line(s: String) { seq = seq.copy(lines = seq.lines + s); launchSeq = seq; changed(); delay(200) }
        fun phase(p: LaunchPhase) { seq = seq.copy(phase = p); launchSeq = seq; changed() }
        fun fail(msg: String) { seq = seq.copy(phase = LaunchPhase.Failed, error = msg); launchSeq = seq; changed() }
        val t0 = System.currentTimeMillis()
        delay(350)
        var config: ConfigEntry? = null
        if (manualVpn) {
            if (!manualReady(country, { line(it) }, { fail(it) })) return
        } else if (viaVpn) {
            line("Route  ${home ?: "??"} → $country  ${countryName(country)}")
            if (!ensureVpnPermission()) return fail("The VPN permission wasn't given.")
            val current = (vpnState as? VpnState.On)?.entry
            if (current?.country == country) {
                config = current
                line("Tunnel already up  ${exitInfo ?: country}")
            } else {
                line("Closing ${service.displayName} so it sees the new country")
                runCatching { app.getSystemService(ActivityManager::class.java).killBackgroundProcesses(pkg) }
                val others = peers.query(500)
                val busyIds = others.flatMap { it.inUse }.toSet()
                val sel = ConfigSelector.order(serversFor(country), { configs.identity(it) }, busyIds) { failures[service.id to "cfg:" + it.id] ?: 0 }
                val ordered = sel.ordered.sortedBy { if (it.id == preferConfig) 0 else 1 }
                if (others.isNotEmpty()) line("${others.size} other TV(s) nearby · ${sel.busy.size} of ${sel.ordered.size} servers in use")
                for (e in ordered) {
                    line("WireGuard  ${e.fileName.removeSuffix(".conf")}")
                    if (connectAndVerify(e, "handoff-vpn")) { config = e; break }
                    failures[service.id to "cfg:" + e.id] = (failures[service.id to "cfg:" + e.id] ?: 0) + 1
                    line("No answer, trying the next server")
                }
                if (config == null) return fail("Couldn't reach a ${countryName(country)} server. Add another $country config from Phone setup.")
                line("Connected  exit ${exitInfo ?: country}")
            }
        } else if (vpnState is VpnState.On) {
            line("VPN off, using your own country")
            vpn.disconnect(); TunnelKeepAliveService.stop(app); exitInfo = null
        }
        phase(LaunchPhase.Loading)
        line("Finding ${d.title.name} on ${service.displayName}")
        val plan = planOpen(service, pkg, d.title, d.serviceIds, country)
        line(if (plan.first().onTitle) "Opening the title directly" else "Opening ${service.displayName}'s search")
        phase(LaunchPhase.Ready)
        delay(1250)
        var result: LaunchResult = LaunchResult.Failed("Nothing to open")
        var used = plan.last()
        for (a in plan) { result = a.start(); used = a; if (result is LaunchResult.Started) break }
        if (result is LaunchResult.Failed) return fail((result as LaunchResult.Failed).reason)
        remember(Watched(d.title, service.id, country, config?.id, System.currentTimeMillis()))
        report.add(if (viaVpn) "handoff" else "watch-now", "Opened ${d.title.name} on ${service.displayName} ($country)", mapOf(
            "service" to service.id, "country" to country, "config" to (config?.fileName ?: ""),
            "candidate" to used.how, "totalMs" to (System.currentTimeMillis() - t0).toString(),
        ))
        delay(1200)
        launchSeq = null; changed()
    }

    private class Attempt(val how: String, val onTitle: Boolean, val start: () -> LaunchResult)

    private fun bestCandidate(service: StreamingService, t: TitleRef, ids: Map<String, String>): DeepLinkCandidate =
        service.candidatesFor(t.type).firstOrNull { it.uriTemplate != null && ids[service.id] != null } ?: StreamingService.OPEN_APP

    /** Most direct first: Wikidata-id link, else JustWatch's link, then the app's search, then the app. */
    private suspend fun planOpen(service: StreamingService, pkg: String, t: TitleRef, ids: Map<String, String>, country: String): List<Attempt> {
        val out = mutableListOf<Attempt>()
        val cand = bestCandidate(service, t, ids)
        if (cand.uriTemplate != null) out += Attempt(cand.label, true) { launcher.launch(pkg, cand, ids[service.id]) }
        else runCatching { justWatch.links(t, country)[service.id] }.getOrNull()?.let { jw ->
            out += Attempt("justwatch", true) { launcher.launchUri(pkg, jw) }
        }
        service.searchUri?.let { s -> out += Attempt("search screen", false) { launcher.launchUri(pkg, s) } }
        out += Attempt(StreamingService.OPEN_APP.label, false) { launcher.launch(pkg, StreamingService.OPEN_APP, null) }
        return out
    }

    private fun countryName(cc: String): String = java.util.Locale("", cc).displayCountry.ifBlank { cc }

    private val historyFile get() = java.io.File(app.filesDir, "watched.json")

    fun history(): List<Watched> = runCatching {
        json.decodeFromString<List<Watched>>(historyFile.readText()).take(HISTORY_MAX)
    }.getOrDefault(emptyList())

    /** Keep Watching shows at most this many titles, newest first. */
    const val HISTORY_MAX = 20

    /** Bumped when [history] changes, so Home rebuilds its Keep Watching row. */
    @Volatile var historyVersion = 0
        private set

    private fun remember(w: Watched) {
        historyVersion++
        val list = (listOf(w) + history().filterNot { it.title.tmdbId == w.title.tmdbId && it.title.type == w.title.type }).take(HISTORY_MAX)
        runCatching { historyFile.writeText(json.encodeToString(list)) }.onFailure { Log.w(TAG, "history save failed", it) }
    }

    var lanUrl: String? = null; private set
    private var lan: LanServer? = null

    fun startLan() {
        if (lan != null) return
        val s = LanServer(this)
        if (s.start()) { lan = s; lanUrl = s.url() }
        changed()
    }

    fun stopLan() { lan?.stop(); lan = null; lanUrl = null }

    override fun onConfigUpload(fileName: String, text: String): String {
        val config = try { ConfigStore.parse(text) } catch (e: Exception) { return "Error: not a valid WireGuard config (${e.message})" }
        var source = "name"
        val country = ConfigCountry.guess(fileName, text) ?: run {
            source = "ip"
            val host = config.peers.firstOrNull()?.endpoint?.orElse(null)?.host
            host?.let { h -> runCatching { runBlocking { ipGeo.lookup(h) }.countryCode }.getOrNull() }
        } ?: run { source = "unknown"; "??" }
        val entry = configs.add(fileName, text, country, source)
        scope.launch { changed() }
        return "Saved as ${entry.country} " + when (source) {
            "name" -> "(from the server name)"
            "ip" -> "(from the server's IP address)"
            else -> "(country unknown)"
        }
    }

    override fun onSettings(form: Map<String, String>): String {
        val done = mutableListOf<String>()
        form["tmdb"]?.trim()?.takeIf { it.isNotEmpty() }?.let { settings.tmdbKey = it; done += "TMDB key" }
        form["home"]?.trim()?.takeIf { it.length == 2 }?.let { settings.homeCountry = it; done += "home country" }
        form["audio"]?.trim()?.takeIf { it.length == 2 }?.let { settings.audioLang = it; done += "audio language" }
        form["nord"]?.trim()?.takeIf { it.isNotEmpty() }?.let { token ->
            importStatus = "Importing NordVPN servers…"
            scope.launch {
                importStatus = runCatching { NordImport.run(token, configs) }
                    .fold({ "NordVPN: added $it servers" }, { "NordVPN: ${it.message}" })
                changed()
            }
            done += "NordVPN (importing, takes about a minute)"
        }
        val piaUser = form["piaUser"]?.trim().orEmpty(); val piaPass = form["piaPass"].orEmpty()
        if (piaUser.isNotEmpty() && piaPass.isNotEmpty()) {
            pia.signIn(piaUser, piaPass)
            scope.launch(Dispatchers.IO) {
                importStatus = runCatching { pia.prepare(settings.homeCountry ?: "US"); pia.countries() }
                    .fold({ piaCountries = it; "PIA: signed in, ${it.size} countries" }, { pia.signOut(); "PIA: ${it.message}" })
                launch(Dispatchers.Main) { changed() }
            }
            done += "PIA sign-in (checking)"
        }
        if (form["piaOut"] == "1") { pia.signOut(); piaCountries = emptySet(); done += "PIA signed out" }
        scope.launch { changed() }
        return if (done.isEmpty()) "Nothing to save" else "Saved: " + done.joinToString()
    }

    override fun statusJson(): String = buildJsonObject {
        put("configs", configs.list().size)
        putJsonArray("countries") { configs.countries().sorted().forEach { add(JsonPrimitive(it)) } }
        put("tmdbKeySet", settings.tmdbKey != null)
        put("tmdbKey", settings.tmdbKeySource)
        put("home", settings.homeCountry ?: "")
        put("audio", settings.audioLang)
        put("vpnMode", settings.vpnMode)
        put("pia", pia.signedIn)
        put("nordConfigs", configs.list().count { it.countrySource == "nord" })
        put("import", importStatus ?: "")
    }.toString()

    override fun reportJson(): String = report.exportJson("embr " + BuildConfig.VERSION_NAME)
}
