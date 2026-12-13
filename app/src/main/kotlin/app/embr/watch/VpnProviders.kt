package app.embr.watch

import android.content.Context
import android.util.Base64
import app.anyware.core.net.Http
import app.anyware.vpn.ConfigEntry
import app.anyware.vpn.ConfigStore
import com.wireguard.crypto.KeyPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.net.InetAddress
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull

/** NordVPN: NordLynx is WireGuard. */
object NordImport {
    private const val API = "https://api.nordvpn.com/v1"

    /** Imports configs for every country Nord has; returns how many. */
    suspend fun run(token: String, store: ConfigStore, perCountry: Int = 2): Int = withContext(Dispatchers.IO) {
        val creds = Http.client.newCall(
            Request.Builder().url("$API/users/services/credentials")
                .header("Authorization", Credentials.basic("token", token.trim())).build(),
        ).execute().use { r ->
            if (r.code == 400 || r.code == 401 || r.code == 403) error("NordVPN didn't accept that token.")
            if (!r.isSuccessful) error("NordVPN answered ${r.code}.")
            Http.json.parseToJsonElement(r.body.string()).jsonObject
        }
        val privateKey = creds.str("nordlynx_private_key") ?: error("NordVPN didn't send a WireGuard key.")
        val countries = Http.getJson("$API/servers/countries").jsonArray.map { it.jsonObject }
        val gate = Semaphore(6)
        val made = coroutineScope {
            countries.map { c ->
                async {
                    gate.withPermit {
                        runCatching { servers(c.str("id")!!, perCountry) }.getOrDefault(emptyList())
                            .map { (host, ip, key) -> Triple(host, c.str("code")!!.uppercase(), config(privateKey, ip, key)) }
                    }
                }
            }.awaitAll().flatten()
        }
        if (made.isEmpty()) error("NordVPN's server list was empty.")
        store.deleteSource("nord")
        made.forEach { (host, cc, text) -> store.add("nord-$host.conf", text, if (cc == "UK") "GB" else cc, "nord") }
        made.size
    }

    private suspend fun servers(countryId: String, n: Int): List<Triple<String, String, String>> {
        val url = "$API/servers/recommendations?filters[servers_technologies][identifier]=wireguard_udp" +
            "&filters[country_id]=$countryId&limit=$n"
        return (Http.getJson(url) as JsonArray).mapNotNull { e ->
            val s = e.jsonObject
            val tech = s["technologies"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { it.str("identifier") == "wireguard_udp" }
            val key = tech?.get("metadata")?.jsonArray?.map { it.jsonObject }?.firstOrNull { it.str("name") == "public_key" }?.str("value")
            val ip = s.str("station")
            if (key == null || ip == null) null else Triple(s.str("hostname")?.removeSuffix(".nordvpn.com") ?: ip, ip, key)
        }
    }

    private fun config(privateKey: String, ip: String, publicKey: String) = """
        [Interface]
        PrivateKey = $privateKey
        Address = 10.5.0.2/32
        DNS = 103.86.96.100, 103.86.99.100

        [Peer]
        PublicKey = $publicKey
        AllowedIPs = 0.0.0.0/0
        Endpoint = $ip:51820
        PersistentKeepalive = 25
    """.trimIndent()
}

/** Private Internet Access: PIA hands out a WireGuard key per server for a sign-in token. */
class PiaProvider(private val context: Context, private val store: ConfigStore) {
    private val prefs = context.getSharedPreferences("pia", Context.MODE_PRIVATE)
    private var token: Pair<String, Long>? = null
    private var regions: List<JsonObject>? = null

    val signedIn: Boolean get() = prefs.contains("login")

    fun signIn(user: String, pass: String) {
        val sealed = store.seal("${user.trim()}\n$pass".toByteArray())
        prefs.edit().putString("login", Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
        token = null
    }

    fun signOut() { prefs.edit().clear().apply(); token = null; store.deleteSource("pia") }

    /** Countries PIA has WireGuard servers in (from its public list, cached). */
    suspend fun countries(): Set<String> = if (!signedIn) emptySet() else
        runCatching { regions().mapNotNull { it.str("country")?.uppercase() }.toSet() }.getOrDefault(emptySet())

    /** Fresh configs for [country] (up to two servers), replacing older PIA ones for it. */
    suspend fun prepare(country: String): List<ConfigEntry> = withContext(Dispatchers.IO) {
        if (!signedIn) return@withContext emptyList()
        val region = regions().filter { it.str("country").equals(country, true) && it.str("offline") != "true" }
            .sortedBy { if (it.str("geo") == "true") 1 else 0 }.firstOrNull() ?: return@withContext emptyList()
        val servers = region["servers"]?.jsonObject?.get("wg")?.jsonArray?.map { it.jsonObject }?.take(2) ?: emptyList()
        val t = token()
        val texts = servers.mapNotNull { s -> runCatching { addKey(s.str("ip")!!, s.str("cn")!!, t) }.getOrNull()?.let { s.str("cn")!! to it } }
        if (texts.isEmpty()) return@withContext emptyList()
        store.deleteSource("pia", country.uppercase())
        texts.map { (cn, text) -> store.add("pia-${region.str("id")}-$cn.conf", text, country.uppercase(), "pia") }
    }

    private suspend fun regions(): List<JsonObject> = regions ?: withContext(Dispatchers.IO) {
        val body = Http.client.newCall(Request.Builder().url("https://serverlist.piaservers.net/vpninfo/servers/v6").build())
            .execute().use { it.body.string() }
        Http.json.parseToJsonElement(body.lineSequence().first()).jsonObject["regions"]!!.jsonArray.map { it.jsonObject }
    }.also { regions = it }

    private fun token(): String {
        token?.let { (t, at) -> if (System.currentTimeMillis() - at < 20 * 3_600_000L) return t }
        val raw = prefs.getString("login", null) ?: error("Not signed in to PIA.")
        val (user, pass) = String(store.unseal(Base64.decode(raw, Base64.NO_WRAP))).split("\n", limit = 2)
        val t = Http.client.newCall(
            Request.Builder().url("https://www.privateinternetaccess.com/api/client/v2/token")
                .post(FormBody.Builder().add("username", user).add("password", pass).build()).build(),
        ).execute().use { r ->
            if (r.code == 401 || r.code == 403) error("PIA didn't accept that username and password.")
            Http.json.parseToJsonElement(r.body.string()).jsonObject.str("token") ?: error("PIA didn't send a token.")
        }
        token = t to System.currentTimeMillis()
        return t
    }

    /** Registers a new key with one server, over TLS checked against PIA's own certificate authority. */
    private fun addKey(ip: String, cn: String, token: String): String {
        val keys = KeyPair()
        val url = "https://$cn:1337/addKey".toHttpUrl().newBuilder()
            .addQueryParameter("pt", token).addQueryParameter("pubkey", keys.publicKey.toBase64()).build()
        val client = Http.client.newBuilder()
            .dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName(ip)) })
            .sslSocketFactory(tls.socketFactory, trust)
            .hostnameVerifier { _, session ->
                (session.peerCertificates.firstOrNull() as? X509Certificate)?.subjectX500Principal?.name
                    ?.split(',')?.any { it.trim().equals("CN=$cn", true) } == true
            }
            .connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .build()
        val reply = client.newCall(Request.Builder().url(url).build()).execute().use { Http.json.parseToJsonElement(it.body.string()).jsonObject }
        if (reply.str("status") != "OK") error("PIA refused the key: ${reply.str("message") ?: reply.str("status")}")
        val dns = reply["dns_servers"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull ?: "10.0.0.243"
        return """
            [Interface]
            PrivateKey = ${keys.privateKey.toBase64()}
            Address = ${reply.str("peer_ip")}
            DNS = $dns

            [Peer]
            PublicKey = ${reply.str("server_key")}
            AllowedIPs = 0.0.0.0/0
            Endpoint = ${reply.str("server_ip")}:${reply.str("server_port")}
            PersistentKeepalive = 25
        """.trimIndent()
    }

    private val trust: X509TrustManager by lazy {
        val ca = context.assets.open("pia-ca.rsa.4096.crt").use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setCertificateEntry("pia", ca) }
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
            .trustManagers.first { it is X509TrustManager } as X509TrustManager
    }
    private val tls: SSLContext by lazy { SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) } }
}
