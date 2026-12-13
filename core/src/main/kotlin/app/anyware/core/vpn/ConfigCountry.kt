package app.anyware.core.vpn

/** Guesses a WireGuard config's exit country from its file name, the server name in the file, or the endpoint's host name. */
object ConfigCountry {
    /** Proton only runs Secure Core entry servers in these countries. */
    private val secureCoreEntries = setOf("CH", "IS", "SE")

    /** XX-YY#n: Secure Core (entry-exit) or a country with a region/state suffix (US-FL#15). */
    private val prefixed = Regex("""(?<![A-Z])([A-Z]{2})-([A-Z]{2})#\d+""")
    private val server = Regex("""(?<![A-Z])([A-Z]{2})(?:-FREE)?#\d+""")
    private val fileName = Regex("""(?:^|[^A-Za-z])([A-Za-z]{2})[-_#]?(?:free[-_#]?)?\d+(?:\.conf)?$""", RegexOption.IGNORE_CASE)

    /** Mullvad "se-got-wg-001", Surfshark "us-nyc.prod.surfshark.com", NordVPN "de1234.nordvpn.com". */
    private val brands = listOf(
        Regex("""(?:^|[^a-z])([a-z]{2})-[a-z]{3}-wg-\d+""", RegexOption.IGNORE_CASE),
        Regex("""(?:^|[^a-z])([a-z]{2})-[a-z]{3}(?:-[a-z0-9]+)?\.prod\.surfshark\.com""", RegexOption.IGNORE_CASE),
        Regex("""(?:^|[^a-z])([a-z]{2})\d+\.nordvpn\.com""", RegexOption.IGNORE_CASE),
    )

    fun guess(fileName: String, text: String): String? {
        val all = fileName + "\n" + text
        for (b in brands) b.find(all)?.let { return normalize(it.groupValues[1].uppercase()) }
        val hay = text + "\n" + fileName.uppercase()
        prefixed.find(hay)?.let { m ->
            val (first, second) = m.destructured
            return normalize(if (first in secureCoreEntries) second else first)
        }
        server.find(hay)?.let { return normalize(it.groupValues[1]) }
        val base = fileName.substringAfterLast('/').removeSuffix(".conf")
        this.fileName.find("$base.conf")?.let {
            return it.groupValues[1].uppercase().takeIf { c -> c != "WG" }?.let(::normalize)
        }
        return null
    }

    /** Proton, Mullvad and Surfshark label the United Kingdom "UK"; the app uses ISO 3166 ("GB"). */
    private fun normalize(code: String): String = if (code == "UK") "GB" else code
}
