package rustify.phone

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class Settings(val client: String = "", val english: Boolean? = null, val theme: String = "night", val friends: Boolean = false, val shown: Boolean = true, val ring: Boolean? = null, val around: Around = Around.Glow, val themes: List<Theme> = emptyList(), val orders: Map<String, Order> = emptyMap(), val start: String = "home", /** artists that are never played */ val blocked: List<String> = emptyList(),
    /** Which [WebApi.GRANT] the last sign-in was. */
    val grant: Int = 0,
    val snow: Boolean = false,
    /** What stands under the lines of the lyrics. */
    val meaning: Boolean = false, val reading: Boolean = false,
    /** A mix goes on when a list is over. */
    val autoplay: Boolean = true,
    /** In the mixes only the songs play that the user does not have yet. */
    val onlyNew: Boolean = false)
/** What moves around the cover. */
@Serializable enum class Around { Glow, Ring, None }
/** What this phone knows of the cuts that are shared with the computer: the number of the last change it has, and the songs that were changed here since. */
@Serializable data class Shared(val at: Long = 0, val changed: Set<String> = emptySet())
/** What nobody else may read: kept encrypted by a key that never leaves the phone. */
@Serializable data class Secrets(val refresh: String = "", val friend: String = "")

val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

/** The files of the program. */
class Store(context: Context) {
    private val home = context.filesDir
    private val secret = File(home, "key.bin")

    fun <T> read(name: String, kind: KSerializer<T>): T? = runCatching { json.decodeFromString(kind, File(home, name).readText()) }.getOrNull()
    /** Written beside and then renamed, so that a file is never half. */
    fun <T> keep(name: String, kind: KSerializer<T>, value: T) { runCatching {
        val file = File(home, name).also { it.parentFile?.mkdirs() }; val new = File(file.path + ".new")
        new.writeText(json.encodeToString(kind, value)); new.renameTo(file)
    } }
    fun named(folder: String, uri: String) = "$folder/" + MessageDigest.getInstance("SHA-256").digest(uri.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    fun forget() { listOf("lists", "rows", "half").forEach { File(home, it).deleteRecursively() }; listOf("me", "cards", "shelves", "last", "opened", "finds").forEach { File(home, it).delete() } }
    fun has(name: String) = File(home, name).exists()
    fun drop(name: String) { File(home, name).delete() }
    /** Only the newest files stay. */
    fun tidy() { for ((folder, most) in listOf("lists" to 60, "rows" to 60, "lyrics" to 600, "curves" to 600, "heard" to 600, "under" to 600)) File(home, folder).listFiles()?.sortedByDescending { it.lastModified() }?.drop(most)?.forEach { it.delete() } }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey("rustify", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("rustify", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun secrets(): Secrets = runCatching {
        val bytes = secret.readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
        json.decodeFromString(Secrets.serializer(), cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
    }.getOrDefault(Secrets())
    @Synchronized fun keep(secrets: Secrets) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val new = File(secret.path + ".new"); new.writeBytes(cipher.iv + cipher.doFinal(json.encodeToString(Secrets.serializer(), secrets).toByteArray())); new.renameTo(secret)
    }
}
