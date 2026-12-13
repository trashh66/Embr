package app.anyware.core.net

/** IPv4 CIDR arithmetic for building a tunnel's allowed IPs. */
object Ipv4Ranges {
    /** Home-network ranges that must stay off the VPN so AnyWare devices can reach each other. */
    val LOCAL = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16")

    /** CIDRs covering [base] minus [exclude], plus [keep]. */
    fun subtract(base: String, exclude: List<String>, keep: List<String> = emptyList()): List<String> {
        var parts = listOf(range(base))
        for (ex in exclude.map(::range)) {
            parts = parts.flatMap { (s, e) ->
                if (ex.second < s || ex.first > e) listOf(s to e)
                else listOfNotNull(if (ex.first > s) s to ex.first - 1 else null, if (ex.second < e) ex.second + 1 to e else null)
            }
        }
        return parts.flatMap { (s, e) -> toCidrs(s, e) } + keep
    }

    fun contains(cidrs: List<String>, ip: String): Boolean {
        val v = parseIp(ip)
        return cidrs.any { val (s, e) = range(it); v in s..e }
    }

    private fun range(cidr: String): Pair<Long, Long> {
        val (ip, bits) = cidr.split("/").let { it[0] to (it.getOrNull(1)?.toInt() ?: 32) }
        val size = 1L shl (32 - bits)
        val start = parseIp(ip) and (size - 1).inv() and 0xFFFFFFFFL
        return start to start + size - 1
    }

    private fun parseIp(ip: String): Long = ip.split(".").fold(0L) { acc, p -> (acc shl 8) or p.toLong() }

    private fun format(v: Long) = listOf(24, 16, 8, 0).joinToString(".") { ((v shr it) and 0xFF).toString() }

    private fun toCidrs(start: Long, end: Long): List<String> {
        val out = mutableListOf<String>()
        var s = start
        while (s <= end) {
            var bits = 32
            while (bits > 0) {
                val size = 1L shl (33 - bits)
                if (s and (size - 1) != 0L || s + size - 1 > end) break
                bits--
            }
            out += "${format(s)}/$bits"
            s += 1L shl (32 - bits)
        }
        return out
    }
}
