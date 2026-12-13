package app.anyware.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class MediaType { MOVIE, TV }

/** A movie or show as found on TMDB. */
@Serializable
data class TitleRef(
    val tmdbId: Int,
    val type: MediaType,
    val name: String,
    val year: String? = null,
    /** TMDB image paths. */
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val overview: String? = null,
) {
    fun posterUrl(width: Int = 342): String? = posterPath?.let { "https://image.tmdb.org/t/p/w$width$it" }
    fun backdropUrl(width: Int = 1280): String? = backdropPath?.let { "https://image.tmdb.org/t/p/w$width$it" }
}

/** TMDB / JustWatch offer types. */
@Serializable
enum class OfferType {
    FLATRATE, FREE, ADS, RENT, BUY;

    val isWatch: Boolean get() = this == FLATRATE || this == FREE || this == ADS
    val isTransactional: Boolean get() = this == RENT || this == BUY
}

/** One way to watch a title in one country. */
@Serializable
data class Offer(
    val country: String,
    val providerId: Int,
    val providerName: String,
    val type: OfferType,
    val serviceId: String? = null,
)

/** An external id for a title on Wikidata. */
@Serializable
data class ExternalId(val property: String, val label: String, val value: String)
