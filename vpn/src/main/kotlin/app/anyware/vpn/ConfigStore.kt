package app.anyware.vpn

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.anyware.core.net.Http
import app.anyware.core.peers.ConfigIdentity
import com.wireguard.config.Config
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What we keep in plain text about a config. */
@Serializable
data class ConfigEntry(
    val id: String,
    val fileName: String,
    val country: String,
    val endpoint: String,
    val addedAt: Long,
    /** How the country was found: "name" (file/server name), "ip" (endpoint lookup) or "manual". */
    val countrySource: String,
)

/** Stores WireGuard configs encrypted with an AES-GCM key that never leaves the Android Keystore. */
class ConfigStore(context: Context) {

    private val dir = File(context.filesDir, "wg").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")
    private val listSerializer = ListSerializer(ConfigEntry.serializer())

    @Synchronized
    fun list(): List<ConfigEntry> =
        if (indexFile.exists()) Http.json.decodeFromString(listSerializer, indexFile.readText()) else emptyList()

    fun countries(): Set<String> = list().map { it.country }.toSet()

    fun forCountry(country: String): List<ConfigEntry> = list().filter { it.country == country }

    /** Parses and stores a config. */
    @Synchronized
    fun add(fileName: String, text: String, country: String, countrySource: String): ConfigEntry {
        val config = parse(text)
        val endpoint = config.peers.firstOrNull()?.endpoint?.orElse(null)?.toString() ?: "?"
        val entry = ConfigEntry(UUID.randomUUID().toString(), fileName, country.uppercase(), endpoint, System.currentTimeMillis(), countrySource)
        File(dir, entry.id + ".bin").writeBytes(encrypt(text.toByteArray()))
        writeIndex(list() + entry)
        return entry
    }

    @Synchronized
    fun setCountry(id: String, country: String) {
        writeIndex(list().map { if (it.id == id) it.copy(country = country.uppercase(), countrySource = "manual") else it })
    }

    @Synchronized
    fun delete(id: String) {
        File(dir, "$id.bin").delete()
        writeIndex(list().filterNot { it.id == id })
    }

    /** Removes every config that came from [source]. */
    @Synchronized
    fun deleteSource(source: String, country: String? = null) {
        val gone = list().filter { it.countrySource == source && (country == null || it.country == country) }
        gone.forEach { File(dir, it.id + ".bin").delete() }
        writeIndex(list() - gone.toSet())
    }

    /** Encrypts a small secret (a sign-in) with the same device-bound key as the configs. */
    fun seal(plain: ByteArray): ByteArray = encrypt(plain)
    fun unseal(data: ByteArray): ByteArray = decrypt(data)

    fun load(entry: ConfigEntry): Config = parse(String(decrypt(File(dir, entry.id + ".bin").readBytes())))

    private val identities = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The same name for this config on every device. */
    fun identity(entry: ConfigEntry): String? = identities[entry.id] ?: runCatching {
        ConfigIdentity.of(load(entry).`interface`.keyPair.publicKey.toBase64())
    }.getOrNull()?.also { identities[entry.id] = it }

    private fun writeIndex(entries: List<ConfigEntry>) {
        indexFile.writeText(Http.json.encodeToString(listSerializer, entries))
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return c.iv + c.doFinal(plain)
    }

    private fun decrypt(data: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12)) }
        return c.doFinal(data, 12, data.size - 12)
    }

    companion object {
        private const val KEY_ALIAS = "anyware-wg-configs"
        private const val TRANSFORM = "AES/GCM/NoPadding"

        fun parse(text: String): Config = Config.parse(text.byteInputStream())
    }
}
