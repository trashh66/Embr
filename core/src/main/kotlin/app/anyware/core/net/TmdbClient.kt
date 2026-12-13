package app.anyware.core.net

import app.anyware.core.model.MediaType
import app.anyware.core.model.Offer
import app.anyware.core.model.OfferType
import app.anyware.core.model.TitleRef
import app.anyware.core.services.ServiceRegistry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl

/** TMDB client. */
class TmdbClient(private val credential: () -> String?) {

    private val base = "https://api.themoviedb.org/3"

    private suspend fun get(path: String, params: Map<String, String> = emptyMap()): JsonObject {
        val cred = credential()?.trim().orEmpty()
        require(cred.isNotEmpty()) { "No TMDB key set. Add it from your phone (Phone setup)." }
        val url = "$base$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
            if (!cred.startsWith("eyJ")) addQueryParameter("api_key", cred)
        }.build().toString()
        val headers = if (cred.startsWith("eyJ")) mapOf("Authorization" to "Bearer $cred") else emptyMap()
        return Http.getJson(url, headers).jsonObject
    }

    suspend fun search(query: String): List<TitleRef> {
        val results = get("/search/multi", mapOf("query" to query, "include_adult" to "false"))["results"]?.jsonArray ?: JsonArray(emptyList())
        return results.mapNotNull { el ->
            val o = el.jsonObject
            val type = when (o.str("media_type")) { "movie" -> MediaType.MOVIE; "tv" -> MediaType.TV; else -> return@mapNotNull null }
            TitleRef(
                tmdbId = o["id"]!!.jsonPrimitive.int,
                type = type,
                name = o.str("title") ?: o.str("name") ?: "?",
                year = (o.str("release_date") ?: o.str("first_air_date"))?.take(4)?.ifBlank { null },
                posterPath = o.str("poster_path"),
                backdropPath = o.str("backdrop_path"),
                overview = o.str("overview")?.ifBlank { null },
            )
        }
    }

    /** Finds a title by name (and year, if given), preferring the requested type. */
    suspend fun find(name: String, year: String?, type: MediaType): TitleRef? {
        val results = search(name).filter { it.type == type }
        return results.firstOrNull { year != null && it.year == year } ?: results.firstOrNull()
    }

    /** All countries' offers in one call. */
    suspend fun watchProviders(title: TitleRef): List<Offer> {
        val path = if (title.type == MediaType.MOVIE) "/movie/${title.tmdbId}/watch/providers" else "/tv/${title.tmdbId}/watch/providers"
        val results = get(path)["results"]?.jsonObject ?: return emptyList()
        val out = mutableListOf<Offer>()
        for ((country, value) in results) {
            val c = value.jsonObject
            for ((key, type) in TYPE_KEYS) {
                c[key]?.jsonArray?.forEach { p ->
                    val po = p.jsonObject
                    val name = po.str("provider_name") ?: return@forEach
                    out += Offer(
                        country = country.uppercase(),
                        providerId = po["provider_id"]?.jsonPrimitive?.intOrNull ?: -1,
                        providerName = name,
                        type = type,
                        serviceId = ServiceRegistry.forProviderName(name)?.id,
                    )
                }
            }
        }
        return out
    }

    private companion object {
        val TYPE_KEYS = listOf(
            "flatrate" to OfferType.FLATRATE, "free" to OfferType.FREE, "ads" to OfferType.ADS,
            "rent" to OfferType.RENT, "buy" to OfferType.BUY,
        )
    }
}

internal fun JsonObject.str(key: String): String? =
    this[key]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it != "null" }
