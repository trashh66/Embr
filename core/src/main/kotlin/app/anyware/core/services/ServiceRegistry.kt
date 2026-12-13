package app.anyware.core.services

import app.anyware.core.model.ExternalId
import app.anyware.core.model.MediaType

/** Whether switching VPN country changes this service's catalog. */
enum class VpnUnlock { YES, PARTIAL, NO }

/** One way to open a title in a streaming app. */
data class DeepLinkCandidate(
    val label: String,
    val uriTemplate: String?,
    val forType: MediaType? = null,
    val extras: Map<String, String> = emptyMap(),
)

data class StreamingService(
    val id: String,
    val displayName: String,
    /** Fire TV package names, most likely first. */
    val packages: List<String>,
    /** Matches TMDB / JustWatch provider names (case-insensitive, whole name). */
    val providerNamePattern: Regex,
    /** Wikidata external-id property labels for this service, most useful first (case-insensitive). */
    val wikidataLabels: List<Regex>,
    val vpnUnlock: VpnUnlock,
    val deepLinks: List<DeepLinkCandidate>,
    /** Opens the app's search screen; the fallback when no title link is known. */
    val searchUri: String? = null,
) {
    fun candidatesFor(type: MediaType): List<DeepLinkCandidate> =
        deepLinks.filter { it.forType == null || it.forType == type } + OPEN_APP

    companion object {
        val OPEN_APP = DeepLinkCandidate("Open app (no title)", null)
    }
}

private fun names(vararg n: String) = Regex("^(" + n.joinToString("|") + ")$", RegexOption.IGNORE_CASE)
private fun label(p: String) = Regex(p, RegexOption.IGNORE_CASE)

object ServiceRegistry {

    val all: List<StreamingService> = listOf(
        StreamingService(
            id = "netflix", displayName = "Netflix",
            packages = listOf("com.netflix.ninja", "com.netflix.mediaclient"),
            providerNamePattern = names("netflix", "netflix basic with ads", "netflix standard with ads", "netflix kids"),
            wikidataLabels = listOf(label("^netflix id$")),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = listOf(
                DeepLinkCandidate("https …/title/{id} + source=30", "https://www.netflix.com/title/{id}", extras = mapOf("source" to "30")),
                DeepLinkCandidate("netflix://title/{id}", "netflix://title/{id}"),
                DeepLinkCandidate("https …/watch/{id} + source=30", "https://www.netflix.com/watch/{id}", extras = mapOf("source" to "30")),
                DeepLinkCandidate("https …/title/{id}", "https://www.netflix.com/title/{id}"),
            ),
        ),
        StreamingService(
            id = "disneyplus", displayName = "Disney+",
            packages = listOf("com.disney.disneyplus"),
            providerNamePattern = names("disney plus", "disney\\+"),
            wikidataLabels = listOf(label("^disney\\+ browse id"), label("^disney\\+ (movie|series) id")),
            vpnUnlock = VpnUnlock.PARTIAL,
            deepLinks = listOf(
                DeepLinkCandidate("…/movies/x/{id}", "https://www.disneyplus.com/movies/x/{id}", MediaType.MOVIE),
                DeepLinkCandidate("…/series/x/{id}", "https://www.disneyplus.com/series/x/{id}", MediaType.TV),
                DeepLinkCandidate("…/video/{id}", "https://www.disneyplus.com/video/{id}"),
                DeepLinkCandidate("…/browse/{id} (entity- ids)", "https://www.disneyplus.com/browse/{id}"),
            ),
        ),
        StreamingService(
            id = "primevideo", displayName = "Prime Video",
            packages = listOf("com.amazon.avod", "com.amazon.firebat", "com.amazon.avod.thirdpartyclient"),
            providerNamePattern = names("amazon prime video", "prime video", "amazon video", "amazon prime video with ads"),
            wikidataLabels = listOf(label("prime video")),
            vpnUnlock = VpnUnlock.NO,
            deepLinks = listOf(
                DeepLinkCandidate("app.primevideo.com/detail?gti=", "https://app.primevideo.com/detail?gti={id}"),
                DeepLinkCandidate("watch.amazon.com/detail?gti=", "https://watch.amazon.com/detail?gti={id}"),
                DeepLinkCandidate("primevideo.com/detail/{id}", "https://www.primevideo.com/detail/{id}"),
                DeepLinkCandidate("amazon.com/gp/video/detail/{id}", "https://www.amazon.com/gp/video/detail/{id}"),
            ),
        ),
        StreamingService(
            id = "appletv", displayName = "Apple TV",
            packages = listOf("com.apple.atve.amazon.appletv", "com.apple.atve.androidtv.appletv"),
            providerNamePattern = names("apple tv plus", "apple tv\\+", "apple tv", "apple tv store"),
            wikidataLabels = listOf(label("^apple tv (movie|show|series) id")),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = listOf(
                DeepLinkCandidate("tv.apple.com/movie/{id}", "https://tv.apple.com/movie/{id}", MediaType.MOVIE),
                DeepLinkCandidate("tv.apple.com/show/{id}", "https://tv.apple.com/show/{id}", MediaType.TV),
                DeepLinkCandidate("tv.apple.com/us/movie/x/{id}", "https://tv.apple.com/us/movie/x/{id}", MediaType.MOVIE),
                DeepLinkCandidate("tv.apple.com/us/show/x/{id}", "https://tv.apple.com/us/show/x/{id}", MediaType.TV),
            ),
        ),
        StreamingService(
            id = "max", displayName = "Max",
            packages = listOf("com.wbd.stream", "com.hbo.hbonow"),
            providerNamePattern = names("max", "hbo max", "max amazon channel"),
            wikidataLabels = listOf(label("^(hbo )?max .*id")),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = listOf(
                DeepLinkCandidate("play.max.com/movie/{id}", "https://play.max.com/movie/{id}", MediaType.MOVIE),
                DeepLinkCandidate("play.max.com/show/{id}", "https://play.max.com/show/{id}", MediaType.TV),
            ),
            searchUri = "https://play.hbomax.com/search",
        ),
        StreamingService(
            id = "hulu", displayName = "Hulu",
            packages = listOf("com.hulu.plus", "com.hulu.livingroomplus"),
            providerNamePattern = names("hulu"),
            wikidataLabels = listOf(label("^hulu (movie|series|show) id")),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = listOf(
                DeepLinkCandidate("hulu.com/movie/{id}", "https://www.hulu.com/movie/{id}", MediaType.MOVIE),
                DeepLinkCandidate("hulu.com/series/{id}", "https://www.hulu.com/series/{id}", MediaType.TV),
                DeepLinkCandidate("hulu.com/watch/{id}", "https://www.hulu.com/watch/{id}"),
            ),
        ),
        StreamingService(
            id = "paramountplus", displayName = "Paramount+",
            packages = listOf("com.cbs.ott", "com.cbs.app"),
            providerNamePattern = names("paramount plus", "paramount\\+", "paramount plus premium", "paramount plus essential"),
            wikidataLabels = listOf(label("^paramount\\+")),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = listOf(
                DeepLinkCandidate("paramountplus.com/movies/x/{id}", "https://www.paramountplus.com/movies/x/{id}/", MediaType.MOVIE),
                DeepLinkCandidate("paramountplus.com/shows/{id}", "https://www.paramountplus.com/shows/{id}/", MediaType.TV),
            ),
        ),
        StreamingService(
            id = "peacock", displayName = "Peacock",
            packages = listOf("com.peacocktv.peacockandroid", "com.peacock.peacockfiretv"),
            providerNamePattern = names("peacock", "peacock premium", "peacock premium plus"),
            wikidataLabels = listOf(label("^peacock")),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = listOf(
                DeepLinkCandidate("peacocktv.com/watch/asset/{id}", "https://www.peacocktv.com/watch/asset/{id}"),
            ),
        ),
        StreamingService(
            id = "bbciplayer", displayName = "BBC iPlayer",
            packages = listOf("bbc.iplayer.android", "uk.co.bbc.iplayer"),
            providerNamePattern = names("bbc iplayer"),
            wikidataLabels = listOf(label("iplayer")),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = listOf(
                DeepLinkCandidate("bbc.co.uk/iplayer/episodes/{id}", "https://www.bbc.co.uk/iplayer/episodes/{id}", MediaType.TV),
                DeepLinkCandidate("bbc.co.uk/iplayer/episode/{id}", "https://www.bbc.co.uk/iplayer/episode/{id}"),
            ),
        ),
        StreamingService(
            id = "crunchyroll", displayName = "Crunchyroll",
            packages = listOf("com.crunchyroll.crunchyroid"),
            providerNamePattern = names("crunchyroll"),
            wikidataLabels = listOf(label("^crunchyroll")),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = listOf(
                DeepLinkCandidate("crunchyroll.com/series/{id}", "https://www.crunchyroll.com/series/{id}", MediaType.TV),
            ),
        ),
        StreamingService(
            id = "tubi", displayName = "Tubi",
            packages = listOf("com.tubitv"),
            providerNamePattern = names("tubi", "tubi tv"),
            wikidataLabels = listOf(label("^tubi")),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = listOf(
                DeepLinkCandidate("tubitv.com/movies/{id}", "https://tubitv.com/movies/{id}", MediaType.MOVIE),
                DeepLinkCandidate("tubitv.com/series/{id}", "https://tubitv.com/series/{id}", MediaType.TV),
            ),
        ),
        StreamingService(
            id = "plutotv", displayName = "Pluto TV",
            packages = listOf("tv.pluto.android"),
            providerNamePattern = names("pluto tv"),
            wikidataLabels = emptyList(),
            vpnUnlock = VpnUnlock.YES,
            deepLinks = emptyList(),
        ),
    )

    private val byId = all.associateBy { it.id }

    fun byId(id: String): StreamingService? = byId[id]

    fun forProviderName(name: String): StreamingService? =
        all.firstOrNull { it.providerNamePattern.matches(name.trim()) }

    /** Every id each service has for a title, best first. */
    fun allServiceIds(ids: List<ExternalId>): Map<String, List<String>> {
        val titleIds = ids.filter { !it.label.contains("episode", true) && !it.label.contains("season", true) }
        return all.mapNotNull { service ->
            val found = service.wikidataLabels.flatMap { pattern -> titleIds.filter { pattern.containsMatchIn(it.label) } }
                .map { it.value }.distinct()
            if (found.isEmpty()) null else service.id to found
        }.toMap()
    }

    /** The best id per service. */
    fun serviceIds(ids: List<ExternalId>): Map<String, String> = allServiceIds(ids).mapValues { it.value.first() }
}
