package app.embr.watch

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import app.anyware.core.net.Http
import app.anyware.core.peers.PeerStatus
import app.anyware.vpn.ConfigStore
import app.anyware.vpn.VpnState
import app.anyware.vpn.WireGuardVpnController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** Another embr or AnyWare TV on the home network, and what it last said. */
data class PeerView(val deviceId: String, val name: String, val status: PeerStatus?, val reachable: Boolean)

/** Lets embr and AnyWare sticks on the same home network see each other. */
class PeerHub(
    context: Context,
    val deviceId: String,
    private val configs: ConfigStore,
    private val vpn: WireGuardVpnController,
) {
    private val app = context.applicationContext
    val deviceName: String = runCatching { android.provider.Settings.Global.getString(app.contentResolver, "device_name") }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: Build.MODEL
    private val serviceName = "embr-${deviceId.take(8)}"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsd by lazy { app.getSystemService(NsdManager::class.java) }

    private data class Endpoint(val deviceId: String, val name: String, val host: String, val port: Int, val serviceName: String)

    private val endpoints = ConcurrentHashMap<String, Endpoint>()
    private val statuses = ConcurrentHashMap<String, PeerStatus>()
    private val answered = ConcurrentHashMap<String, Boolean>()
    private val _peers = MutableStateFlow<List<PeerView>>(emptyList())
    /** Other sticks seen on the network, for the Settings > VPN screen. */
    val peers: StateFlow<List<PeerView>> = _peers.asStateFlow()

    private var started = false
    private var server: ServerSocket? = null
    private val resolveQueue = Channel<NsdServiceInfo>(Channel.UNLIMITED)

    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            runCatching { startServer() }.onFailure { Log.w(TAG, "peer server failed: ${it.message}") }
            server?.let { runCatching { register(it.localPort) }.onFailure { e -> Log.w(TAG, "register failed: ${e.message}") } }
            runCatching { discover() }.onFailure { Log.w(TAG, "discovery failed: ${it.message}") }
        }
        scope.launch { for (info in resolveQueue) resolve(info) }
        scope.launch { vpn.state.collect { s -> if (s !is VpnState.Switching) pushAll() } }
    }

    /** This stick's status: the configs it is connected with right now. */
    fun myStatus(): PeerStatus {
        val on = vpn.state.value as? VpnState.On
        return PeerStatus(
            deviceId = deviceId, name = deviceName,
            inUse = listOfNotNull(on?.entry?.let { configs.identity(it) }),
            country = on?.entry?.country, updatedAt = System.currentTimeMillis(),
        )
    }

    /** Asks every known stick what it's using, waiting at most [timeoutMs]. */
    suspend fun query(timeoutMs: Long = 500): List<PeerStatus> = withContext(Dispatchers.IO) {
        val asked = endpoints.values.map { ep ->
            async {
                runCatching {
                    rawHttp(ep, "GET", "/status", null, timeoutMs.toInt())?.let { Http.json.decodeFromString(PeerStatus.serializer(), it) }
                }.onFailure { Log.w(TAG, "status from ${ep.name} failed: ${it.javaClass.simpleName} ${it.message}") }
                    .getOrNull().also { s -> answered[ep.deviceId] = s != null; if (s != null) statuses[ep.deviceId] = s }
            }
        }
        withTimeoutOrNull(timeoutMs + 200) { asked.awaitAll() }
        publish()
        val freshCutoff = System.currentTimeMillis() - 30 * 60_000
        statuses.values.filter { it.deviceId != deviceId && (answered[it.deviceId] == true || it.updatedAt > freshCutoff) }
    }

    private fun startServer() {
        val s = ServerSocket(0)
        server = s
        scope.launch {
            while (!s.isClosed) {
                val sock = runCatching { s.accept() }.getOrNull() ?: continue
                launch { runCatching { handle(sock) }; runCatching { sock.close() } }
            }
        }
    }

    private fun isLocal(a: InetAddress) = a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress

    private fun handle(sock: Socket) {
        sock.soTimeout = 3000
        if (!isLocal(sock.inetAddress)) return
        val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
        val requestLine = reader.readLine() ?: return
        var length = 0
        while (true) {
            val h = reader.readLine() ?: break
            if (h.isEmpty()) break
            if (h.startsWith("Content-Length:", ignoreCase = true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val (method, path) = requestLine.split(" ").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
        val (code, body) = when {
            method == "GET" && path == "/status" -> 200 to Http.json.encodeToString(PeerStatus.serializer(), myStatus())
            method == "POST" && path == "/event" && length in 1..8192 -> {
                val buf = CharArray(length); var read = 0
                while (read < length) { val n = reader.read(buf, read, length - read); if (n < 0) break; read += n }
                runCatching { Http.json.decodeFromString(PeerStatus.serializer(), String(buf, 0, read)) }.getOrNull()?.let { st ->
                    if (st.deviceId != deviceId) { statuses[st.deviceId] = st; answered[st.deviceId] = true; publish() }
                }
                200 to "{}"
            }
            else -> 404 to "{}"
        }
        val bytes = body.toByteArray()
        sock.getOutputStream().apply {
            write("HTTP/1.1 $code OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes); flush()
        }
    }

    private fun pushAll() {
        if (endpoints.isEmpty()) return
        val json = Http.json.encodeToString(PeerStatus.serializer(), myStatus())
        endpoints.values.forEach { ep ->
            scope.launch {
                runCatching { rawHttp(ep, "POST", "/event", json, 1500) }
                    .onFailure { Log.w(TAG, "push to ${ep.name} failed: ${it.javaClass.simpleName} ${it.message}") }
            }
        }
    }

    /** A bare HTTP/1.1 request over a socket. */
    private fun rawHttp(ep: Endpoint, method: String, path: String, body: String?, timeoutMs: Int): String? {
        Socket().use { s ->
            s.connect(java.net.InetSocketAddress(InetAddress.getByName(ep.host), ep.port), timeoutMs)
            s.soTimeout = timeoutMs
            val bytes = body?.toByteArray() ?: ByteArray(0)
            s.getOutputStream().apply {
                write(("$method $path HTTP/1.1\r\nHost: ${ep.host}\r\nConnection: close\r\n" +
                    (if (body != null) "Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\n" else "") + "\r\n").toByteArray())
                write(bytes); flush()
            }
            val reply = s.getInputStream().readBytes().decodeToString()
            val code = reply.substringBefore("\r\n").split(" ").getOrNull(1)?.toIntOrNull() ?: return null
            return if (code in 200..299) reply.substringAfter("\r\n\r\n") else null
        }
    }

    private fun register(port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = this@PeerHub.serviceName
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("id", deviceId)
            setAttribute("name", deviceName.take(40))
        }
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) { Log.i(TAG, "advertised as ${i.serviceName} on port $port") }
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) { Log.w(TAG, "register failed $code") }
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        })
    }

    private fun discover() {
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                if (!info.serviceName.startsWith(serviceName)) resolveQueue.trySend(info)
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                endpoints.values.filter { it.serviceName == info.serviceName }.forEach { endpoints.remove(it.deviceId) }
                publish()
            }
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { Log.w(TAG, "discovery failed $code") }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        })
    }

    /** Android 9 resolves one service at a time, so resolves are queued. */
    private suspend fun resolve(info: NsdServiceInfo) {
        val resolved = withTimeoutOrNull(5000) {
            suspendCancellableCoroutine<NsdServiceInfo?> { cont ->
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(i: NsdServiceInfo) { if (cont.isActive) cont.resume(i) }
                    override fun onResolveFailed(i: NsdServiceInfo, code: Int) { if (cont.isActive) cont.resume(null) }
                })
            }
        } ?: return
        val host = resolved.host?.hostAddress ?: return
        val id = resolved.attributes["id"]?.decodeToString()?.takeIf { it.isNotBlank() } ?: resolved.serviceName
        if (id == deviceId) return
        val name = resolved.attributes["name"]?.decodeToString()?.takeIf { it.isNotBlank() } ?: resolved.serviceName
        endpoints[id] = Endpoint(id, name, host, resolved.port, resolved.serviceName)
        publish()
        query(1500)
    }

    private fun publish() {
        _peers.value = endpoints.values.map { ep ->
            PeerView(ep.deviceId, statuses[ep.deviceId]?.name ?: ep.name, statuses[ep.deviceId], answered[ep.deviceId] == true)
        }.sortedBy { it.name }
    }

    companion object {
        private const val TAG = "EmbrPeers"
        const val SERVICE_TYPE = "_anyware._tcp"
    }
}
