package app.anyware.core.net

import kotlinx.serialization.json.jsonObject

data class GeoResult(val ip: String, val countryCode: String, val city: String?, val org: String?, val source: String)

/** Finds the country of the public IP (or of [ip]) using free, keyless services, trying each in turn. */
class IpGeoClient {

    suspend fun lookup(ip: String? = null): GeoResult {
        val errors = mutableListOf<String>()
        for (provider in providers) {
            try {
                return provider(ip)
            } catch (e: Exception) {
                errors += e.message ?: e.javaClass.simpleName
            }
        }
        throw java.io.IOException("All IP lookups failed: " + errors.joinToString("; "))
    }

    private val providers: List<suspend (String?) -> GeoResult> = listOf(
        { ip ->
            val o = Http.getJson("https://ipwho.is/" + (ip ?: "")).jsonObject
            require(o.str("success") != "false") { "ipwho.is: ${o.str("message")}" }
            GeoResult(o.str("ip")!!, o.str("country_code")!!, o.str("city"), o["connection"]?.jsonObject?.str("org"), "ipwho.is")
        },
        { ip ->
            val o = Http.getJson("https://ipapi.co/" + (ip?.let { "$it/" } ?: "") + "json/").jsonObject
            require(o.str("error") != "true") { "ipapi.co: ${o.str("reason")}" }
            GeoResult(o.str("ip")!!, o.str("country_code")!!, o.str("city"), o.str("org"), "ipapi.co")
        },
        { ip ->
            val o = Http.getJson("https://api.country.is/" + (ip ?: "")).jsonObject
            GeoResult(o.str("ip")!!, o.str("country")!!, null, null, "country.is")
        },
    )
}
