package app.anyware.core.grouping

import app.anyware.core.model.Offer
import app.anyware.core.services.ServiceRegistry
import app.anyware.core.services.StreamingService
import app.anyware.core.services.VpnUnlock

data class GroupingInput(
    val offers: List<Offer>,
    /** Service ids whose app is installed on this Fire TV. */
    val installedServices: Set<String>,
    val homeCountry: String,
    /** Countries with at least one imported WireGuard config. */
    val vpnCountries: Set<String>,
    /** Service ids we have a title id for (so we can open the title, not just the app). */
    val deepLinkServices: Set<String> = emptySet(),
    val preferredAudioLang: String = "en",
    /** Recent failed handoffs per (serviceId, country). */
    val failures: Map<Pair<String, String>, Int> = emptyMap(),
)

data class RemoteOption(val offer: Offer, val service: StreamingService, val score: Int)

data class RemoteGroup(val service: StreamingService, val best: RemoteOption, val others: List<RemoteOption>)

data class Groups(
    val watchNow: List<Offer>,
    val viaVpn: List<RemoteGroup>,
    val getApp: List<Offer>,
    val rentBuy: List<Offer>,
    /** Available abroad on an installed app, but there is no config for that country yet. */
    val missingConfig: List<Offer>,
) {
    val isEmpty get() = watchNow.isEmpty() && viaVpn.isEmpty() && getApp.isEmpty() && rentBuy.isEmpty()
}

/** Implements PLAN.md §4.4. */
object AvailabilityGrouper {

    fun group(input: GroupingInput): Groups {
        val home = input.homeCountry.uppercase()
        val offers = input.offers.distinctBy { listOf(it.country, it.providerId, it.type) }
        val watch = offers.filter { it.type.isWatch }

        val local = watch
            .filter { it.country == home && it.serviceId in input.installedServices }
            .distinctBy { it.serviceId }
        val getApp = watch
            .filter { it.country == home && it.serviceId !in input.installedServices }
            .distinctBy { it.serviceId ?: it.providerName }

        val unlockableAbroad = watch.filter { o ->
            o.country != home &&
                o.serviceId in input.installedServices &&
                o.serviceId !in local.map { it.serviceId }.toSet() &&
                ServiceRegistry.byId(o.serviceId!!)?.vpnUnlock != VpnUnlock.NO
        }
        val remote = unlockableAbroad
            .filter { it.country in input.vpnCountries }
            .distinctBy { it.serviceId to it.country }
            .map { o ->
                val service = ServiceRegistry.byId(o.serviceId!!)!!
                RemoteOption(o, service, score(o, service, input))
            }
            .sortedWith(compareByDescending<RemoteOption> { it.score }.thenBy { it.offer.country })

        val viaVpn = remote.groupBy { it.service.id }
            .map { (_, opts) -> RemoteGroup(opts.first().service, opts.first(), opts.drop(1)) }
            .sortedByDescending { it.best.score }

        val missingConfig = unlockableAbroad
            .filter { it.country !in input.vpnCountries }
            .distinctBy { it.serviceId to it.country }

        val rentBuy = if (local.isEmpty() && viaVpn.isEmpty()) {
            offers.filter { it.country == home && it.type.isTransactional }
                .distinctBy { (it.serviceId ?: it.providerName) to it.type }
        } else emptyList()

        return Groups(local, viaVpn, getApp, rentBuy, missingConfig)
    }

    internal fun score(o: Offer, service: StreamingService, input: GroupingInput): Int {
        var s = 0
        if (service.id in input.deepLinkServices) s += 30
        if (CountryLanguages.primary(o.country) == input.preferredAudioLang.lowercase()) s += 15
        if (service.vpnUnlock == VpnUnlock.YES) s += 5
        s -= 20 * (input.failures[service.id to o.country] ?: 0)
        return s
    }
}

/** Main language per country, used as a free stand-in for audio-language data. */
object CountryLanguages {
    private val map = mapOf(
        "US" to "en", "GB" to "en", "IE" to "en", "CA" to "en", "AU" to "en", "NZ" to "en", "ZA" to "en", "IN" to "en", "SG" to "en", "PH" to "en",
        "FR" to "fr", "BE" to "fr", "CH" to "de", "DE" to "de", "AT" to "de", "IT" to "it", "ES" to "es", "MX" to "es", "AR" to "es",
        "CO" to "es", "CL" to "es", "PE" to "es", "BR" to "pt", "PT" to "pt", "NL" to "nl", "SE" to "sv", "NO" to "no", "DK" to "da",
        "FI" to "fi", "PL" to "pl", "CZ" to "cs", "HU" to "hu", "RO" to "ro", "GR" to "el", "TR" to "tr", "JP" to "ja", "KR" to "ko",
        "TW" to "zh", "HK" to "zh", "IL" to "he", "UA" to "uk",
    )
    fun primary(country: String): String? = map[country.uppercase()]
}
