package app.anyware.core

import app.anyware.core.model.MediaType

data class SampleTitle(val name: String, val year: String, val type: MediaType)

/** The 30 titles used by the M0 data test: a mix of services, regions and ages. */
object SampleTitles {
    val all = listOf(
        SampleTitle("Inception", "2010", MediaType.MOVIE),
        SampleTitle("The Dark Knight", "2008", MediaType.MOVIE),
        SampleTitle("Interstellar", "2014", MediaType.MOVIE),
        SampleTitle("Pulp Fiction", "1994", MediaType.MOVIE),
        SampleTitle("The Matrix", "1999", MediaType.MOVIE),
        SampleTitle("Shrek", "2001", MediaType.MOVIE),
        SampleTitle("Spirited Away", "2001", MediaType.MOVIE),
        SampleTitle("Parasite", "2019", MediaType.MOVIE),
        SampleTitle("Dune", "2021", MediaType.MOVIE),
        SampleTitle("Oppenheimer", "2023", MediaType.MOVIE),
        SampleTitle("Barbie", "2023", MediaType.MOVIE),
        SampleTitle("Everything Everywhere All at Once", "2022", MediaType.MOVIE),
        SampleTitle("The Social Network", "2010", MediaType.MOVIE),
        SampleTitle("Mad Max: Fury Road", "2015", MediaType.MOVIE),
        SampleTitle("Top Gun: Maverick", "2022", MediaType.MOVIE),
        SampleTitle("Breaking Bad", "2008", MediaType.TV),
        SampleTitle("The Office", "2005", MediaType.TV),
        SampleTitle("Friends", "1994", MediaType.TV),
        SampleTitle("Stranger Things", "2016", MediaType.TV),
        SampleTitle("The Mandalorian", "2019", MediaType.TV),
        SampleTitle("Ted Lasso", "2020", MediaType.TV),
        SampleTitle("House of the Dragon", "2022", MediaType.TV),
        SampleTitle("The Boys", "2019", MediaType.TV),
        SampleTitle("Squid Game", "2021", MediaType.TV),
        SampleTitle("Severance", "2022", MediaType.TV),
        SampleTitle("Peaky Blinders", "2013", MediaType.TV),
        SampleTitle("The Bear", "2022", MediaType.TV),
        SampleTitle("Doctor Who", "2005", MediaType.TV),
        SampleTitle("Seinfeld", "1989", MediaType.TV),
        SampleTitle("Rick and Morty", "2013", MediaType.TV),
    )
}
