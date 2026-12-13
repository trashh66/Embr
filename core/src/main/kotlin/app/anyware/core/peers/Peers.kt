package app.anyware.core.peers

import kotlinx.serialization.Serializable
import java.security.MessageDigest

/** What one AnyWare tells the others on the home network. */
@Serializable
data class PeerStatus(
    val deviceId: String,
    val name: String,
    /** [ConfigIdentity] of each config this device is connected with right now (empty when the VPN is off). */
    val inUse: List<String> = emptyList(),
    val country: String? = null,
    val updatedAt: Long = 0,
)

/** Names a WireGuard config the same way on every device. */
object ConfigIdentity {
    fun of(clientPublicKeyBase64: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("anyware|${clientPublicKeyBase64.trim()}".toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}

/** Configs in the order to try them, and which of them another device is using. */
data class Selection<T>(val ordered: List<T>, val busy: Set<T>)

object ConfigSelector {
    /** Free configs first (fewest failures first), then the ones another device is using, as a last resort. */
    fun <T> order(candidates: List<T>, idOf: (T) -> String?, busyIds: Set<String>, failures: (T) -> Int = { 0 }): Selection<T> {
        val (busy, free) = candidates.partition { c -> idOf(c)?.let { it in busyIds } == true }
        return Selection(free.sortedBy(failures) + busy.sortedBy(failures), busy.toSet())
    }
}
