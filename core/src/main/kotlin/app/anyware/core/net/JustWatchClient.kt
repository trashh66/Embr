package app.anyware.core.net

import app.anyware.core.model.MediaType
import app.anyware.core.model.TitleRef
import app.anyware.core.services.ServiceRegistry
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Per-country "open this title in that app" links from JustWatch, used when Wikidata has no id for a service. */
class JustWatchClient {

    private val cache = mutableMapOf<String, Map<String, String>>()

    /** Service id → link for [title] in [country]. */
    suspend fun links(title: TitleRef, country: String): Map<String, String> {
        val key = "${title.type}:${title.tmdbId}:$country"
        cache[key]?.let { return it }
        val body = buildJsonObject {
            put("query", QUERY)
            put("variables", buildJsonObject {
                put("c", country.uppercase())
                put("q", title.name)
            })
        }.toString()
        val reply = Http.postJson(ENDPOINT, body, userAgent = "Mozilla/5.0 (Linux; Android 9; AFT) AnyWare")
        return parseLinks(reply, title).also { cache[key] = it }
    }

    companion object {
        const val ENDPOINT = "https://apis.justwatch.com/graphql"

        val QUERY = """
            query AnyWareLinks(${'$'}c: Country!, ${'$'}q: String!) {
              popularTitles(country: ${'$'}c, first: 8, filter: { searchQuery: ${'$'}q }) {
                edges { node {
                  objectType
                  content(country: ${'$'}c, language: "en") { externalIds { tmdbId } }
                  offers(country: ${'$'}c, platform: WEB) {
                    standardWebURL
                    deeplinkURL(platform: ANDROID_TV)
                    package { clearName }
                  }
                } }
              }
            }
        """.trimIndent()

        /** Picks the search result with [title]'s TMDB id and type, and maps its offers to service ids. */
        fun parseLinks(reply: JsonElement, title: TitleRef): Map<String, String> {
            val wantType = if (title.type == MediaType.MOVIE) "MOVIE" else "SHOW"
            val edges = reply.jsonObject["data"]?.obj()?.get("popularTitles")?.obj()?.get("edges")?.jsonArray ?: return emptyMap()
            val node = edges.map { it.jsonObject["node"]!!.jsonObject }.firstOrNull { n ->
                n.str("objectType") == wantType &&
                    n["content"]?.obj()?.get("externalIds")?.obj()?.str("tmdbId") == title.tmdbId.toString()
            } ?: return emptyMap()
            val out = linkedMapOf<String, String>()
            node["offers"]?.takeIf { it !is JsonNull }?.jsonArray?.forEach { o ->
                val offer = o.jsonObject
                val name = offer["package"]?.obj()?.str("clearName") ?: return@forEach
                val service = ServiceRegistry.forProviderName(name) ?: return@forEach
                val link = offer.str("deeplinkURL")?.takeIf { it.startsWith("intent://") } ?: offer.str("standardWebURL") ?: return@forEach
                out.putIfAbsent(service.id, link)
            }
            return out
        }

        private fun JsonElement.obj(): JsonObject? = this as? JsonObject
        private fun JsonObject.str(k: String): String? = (this[k]?.takeIf { it !is JsonNull })?.jsonPrimitive?.contentOrNull
    }
}
