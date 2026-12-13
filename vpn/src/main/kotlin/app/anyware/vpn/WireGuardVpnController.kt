package app.anyware.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import app.anyware.core.net.Ipv4Ranges
import com.wireguard.config.Config
import com.wireguard.config.InetNetwork
import com.wireguard.config.Peer
import java.net.Inet4Address
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface VpnState {
    data object Off : VpnState
    data class Switching(val country: String) : VpnState
    data class On(val entry: ConfigEntry) : VpnState
    data class Failed(val message: String) : VpnState
}

/** Timings for one connect, in milliseconds from the start of the call. */
data class ConnectTiming(
    val downMs: Long,
    val upMs: Long,
    /** Null if no WireGuard handshake was seen before the timeout. */
    val handshakeMs: Long?,
)

/** Runs embr's own WireGuard tunnel (GoBackend) with the user's WireGuard configs. */
class WireGuardVpnController(context: Context, private val store: ConfigStore) {

    private val appContext = context.applicationContext
    private val backend by lazy { GoBackend(appContext) }
    private val mutex = Mutex()

    private val _state = MutableStateFlow<VpnState>(VpnState.Off)
    val state: StateFlow<VpnState> = _state.asStateFlow()

    private val tunnel = object : Tunnel {
        override fun getName() = "anyware"
        override fun onStateChange(newState: Tunnel.State) {
            if (newState == Tunnel.State.DOWN && _state.value is VpnState.On) _state.value = VpnState.Off
        }
    }

    /** Non-null when Android still needs the user to allow AnyWare to create a VPN. */
    fun permissionIntent(): Intent? = VpnService.prepare(appContext)

    suspend fun connect(entry: ConfigEntry, handshakeTimeoutMs: Long = 15_000): ConnectTiming = mutex.withLock {
        withContext(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            _state.value = VpnState.Switching(entry.country)
            try {
                if (backend.getState(tunnel) == Tunnel.State.UP) backend.setState(tunnel, Tunnel.State.DOWN, null)
                val tDown = System.currentTimeMillis() - t0
                backend.setState(tunnel, Tunnel.State.UP, withLocalBypass(store.load(entry)))
                val tUp = System.currentTimeMillis() - t0
                val handshake = awaitHandshake(t0, handshakeTimeoutMs)
                _state.value = VpnState.On(entry)
                ConnectTiming(tDown, tUp, handshake)
            } catch (e: Exception) {
                _state.value = VpnState.Failed(describe(e))
                throw IllegalStateException(describe(e), e)
            }
        }
    }

    suspend fun disconnect() = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching { backend.setState(tunnel, Tunnel.State.DOWN, null) }
            _state.value = VpnState.Off
        }
    }

    /** Time of the latest handshake with the server, or null if none yet. */
    fun latestHandshakeMillis(): Long? = runCatching {
        val stats = backend.getStatistics(tunnel)
        stats.peers().maxOfOrNull { stats.peer(it)?.latestHandshakeEpochMillis() ?: 0L }?.takeIf { it > 0 }
    }.getOrNull()

    fun isAlwaysOnElsewhere(): Boolean = runCatching { backend.isAlwaysOn }.getOrDefault(false)

    private suspend fun awaitHandshake(t0: Long, timeoutMs: Long): Long? {
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            val hs = latestHandshakeMillis()
            if (hs != null && hs >= t0 - 1000) return System.currentTimeMillis() - t0
            delay(100)
        }
        return null
    }

    /** Keeps the home network off the tunnel so AnyWare devices can still reach each other while the VPN is up. */
    private fun withLocalBypass(cfg: Config): Config {
        val dns = cfg.`interface`.dnsServers.filterIsInstance<Inet4Address>().map { "${it.hostAddress}/32" }
        val peers = cfg.peers.map { p ->
            val isFull = { n: InetNetwork -> n.address is Inet4Address && n.mask == 0 }
            if (p.allowedIps.none(isFull)) return@map p
            Peer.Builder().apply {
                setPublicKey(p.publicKey)
                p.endpoint.ifPresent { setEndpoint(it) }
                p.preSharedKey.ifPresent { setPreSharedKey(it) }
                p.persistentKeepalive.ifPresent { setPersistentKeepalive(it) }
                addAllowedIps(p.allowedIps.filterNot(isFull))
                Ipv4Ranges.subtract("0.0.0.0/0", Ipv4Ranges.LOCAL, keep = dns).forEach { addAllowedIp(InetNetwork.parse(it)) }
            }.build()
        }
        return Config.Builder().setInterface(cfg.`interface`).addPeers(peers).build()
    }

    private fun describe(e: Exception): String {
        val reason = (e as? com.wireguard.android.backend.BackendException)?.reason?.name
        return when (reason) {
            "VPN_NOT_AUTHORIZED" -> "embr isn't allowed to create a VPN yet. If another VPN app is set to Always-on, turn that off."
            null -> e.message ?: e.javaClass.simpleName
            else -> "WireGuard error: $reason"
        }
    }
}
