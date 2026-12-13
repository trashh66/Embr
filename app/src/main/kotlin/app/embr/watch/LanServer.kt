package app.embr.watch

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.security.SecureRandom
import kotlin.concurrent.thread

interface LanHandler {
    /** Stores an uploaded WireGuard config; returns a one-line result for the phone. */
    fun onConfigUpload(fileName: String, text: String): String
    fun onSettings(form: Map<String, String>): String
    fun statusJson(): String
    fun reportJson(): String
}

/** A tiny HTTP server on the local network so a phone can send configs and keys to the TV and download the test report. */
class LanServer(private val handler: LanHandler) {

    val token: String = (1..8).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
    private var server: ServerSocket? = null
    var port: Int = 0
        private set

    fun start(): Boolean {
        for (p in 8765..8775) {
            try {
                val s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(p))
                server = s
                port = p
                thread(name = "lan-accept", isDaemon = true) { acceptLoop(s) }
                return true
            } catch (_: Exception) { }
        }
        return false
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    fun url(): String? = localIpv4()?.let { "http://$it:$port/?t=$token" }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val socket = try { s.accept() } catch (_: SocketException) { return }
            thread(name = "lan-conn", isDaemon = true) { socket.use { handle(it) } }
        }
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 15_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        try {
            val head = readHead(input) ?: return
            val lines = head.split("\r\n")
            val (method, target) = lines.first().split(" ").let { it[0] to it.getOrElse(1) { "/" } }
            val headers = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
            val path = target.substringBefore('?')
            val query = parseForm(target.substringAfter('?', ""))
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            if (length > MAX_BODY) return respond(out, 413, "text/plain", "Too large")
            val body = ByteArray(length).also { readFully(input, it) }

            if (query["t"] != token) return respond(out, 403, "text/plain", "Wrong or missing token. Scan the QR code on the TV again.")
            when {
                method == "GET" && path == "/" -> respond(out, 200, "text/html; charset=utf-8", PhonePage.html)
                method == "GET" && path == "/status" -> respond(out, 200, "application/json", handler.statusJson())
                method == "GET" && path == "/report.json" -> respond(
                    out, 200, "application/json", handler.reportJson(),
                    extra = "Content-Disposition: attachment; filename=\"anyware-m0-report.json\"\r\n",
                )
                method == "POST" && path == "/upload" -> respond(out, 200, "text/plain; charset=utf-8", handler.onConfigUpload(query["name"] ?: "config.conf", String(body)))
                method == "POST" && path == "/settings" -> respond(out, 200, "text/plain; charset=utf-8", handler.onSettings(parseForm(String(body))))
                else -> respond(out, 404, "text/plain", "Not found")
            }
        } catch (e: Exception) {
            runCatching { respond(out, 500, "text/plain; charset=utf-8", "Error: ${e.message}") }
        }
    }

    private fun readHead(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        var matched = 0
        val end = byteArrayOf(13, 10, 13, 10)
        while (true) {
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            matched = if (b.toByte() == end[matched]) matched + 1 else if (b == 13) 1 else 0
            if (matched == 4) return buf.toString("ISO-8859-1").trimEnd()
            if (buf.size() > 16_384) return null
        }
    }

    private fun readFully(input: BufferedInputStream, into: ByteArray) {
        var off = 0
        while (off < into.size) {
            val n = input.read(into, off, into.size - off)
            if (n < 0) break
            off += n
        }
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: String, extra: String = "") {
        val bytes = body.toByteArray()
        val status = mapOf(200 to "OK", 403 to "Forbidden", 404 to "Not Found", 413 to "Payload Too Large", 500 to "Internal Server Error")[code] ?: "OK"
        out.write("HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n$extra\r\n".toByteArray())
        out.write(bytes)
        out.flush()
    }

    companion object {
        private const val MAX_BODY = 256 * 1024
        private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
        private val random = SecureRandom()

        fun parseForm(s: String): Map<String, String> = s.split('&').filter { it.isNotBlank() }.associate {
            val k = it.substringBefore('=')
            val v = it.substringAfter('=', "")
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }

        /** The TV's address on the home network (Wi-Fi or Ethernet), skipping VPN tunnels. */
        fun localIpv4(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.name.startsWith("tun") && !it.name.startsWith("wg") }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
