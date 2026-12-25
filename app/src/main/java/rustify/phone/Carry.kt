package rustify.phone

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

private const val PIECE = 1 shl 20 // as in the server
private const val LARGEST = 50L shl 20
private val MUSIC = setOf("mp3", "m4a", "mp4", "aac", "flac", "wav", "ogg", "opus")

/** What came of it: the files that the server knows to be here, and the new ones. `more`: something was given and there is more to do. */
class Carried(val sent: Set<String>, val came: List<Mine>, val more: Boolean)

/** A name that comes from elsewhere, so that it is surely only the name of a song. */
fun songName(name: String): String? {
    val clean = name.map { if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it }.joinToString("")
    val stem = clean.substringBeforeLast('.', "").trim().take(80); val ending = clean.substringAfterLast('.', "")
    return if (ending.lowercase() !in MUSIC) null else (if (stem.isEmpty() || stem.startsWith('.')) "_" else "") + "$stem.$ending"
}

/** Brings the own files to the user's other devices through the friends' server, in pieces, and fetches theirs. Not on the main thread. */
class Carrier(private val context: Context, private val http: OkHttpClient, private val server: String, private val key: String, private val me: Card) {
    private fun tell(songs: JsonObjectBuilder.() -> Unit): JsonElement? {
        val body = buildJsonObject { put("key", key); put("name", me.name); put("cover", me.cover); putJsonObject("songs", songs) }.toString()
        return runCatching { http.newCall(Request.Builder().url(server).post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { if (it.code == 200) Json.parseToJsonElement(it.body.string())["songs"] else null } }.getOrNull()?.takeIf { it is JsonObject }
    }
    private fun piece(id: String, n: Int) = Request.Builder().url(server).header("rustify-key", key).header("file", id).header("part", "$n")
    /** The net may be away for a moment. */
    private fun <T> again(job: () -> T?): T? { for (wait in listOf(1000L, 4000L, 0L)) { runCatching(job).getOrNull()?.let { return it }; Thread.sleep(wait) }; return null }

    private fun about(file: Uri): Pair<String, Long>? = runCatching {
        if (file.scheme == "file") File(file.path!!).let { it.name to it.length() }
        else context.contentResolver.query(file, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) to it.getLong(1) else null }
    }.getOrNull()

    fun go(files: Files): Carried? {
        val (new, gone) = files.untold()
        val songs = new.mapNotNull { m -> about(Uri.parse(m.file))?.takeIf { it.second in 1..LARGEST }?.let { m.id to it } }
        var work: JsonElement = JsonNull
        for (part in songs.chunked(200).ifEmpty { listOf(emptyList()) }) work = tell {
            putJsonObject("have") { part.forEach { (id, it) -> putJsonArray(id) { add(it.first); add(it.second) } } }
            putJsonArray("gone") { gone.forEach { add(it) } }
        } ?: return null
        var done = 0; var left = 0
        for (id in work["want"].list.map { it.str }) if (files.songs.find { it.id == id }?.let { give(id, Uri.parse(it.file)) } == true) done++ else left++
        val came = work["get"].list.mapNotNull { song ->
            val id = song["file"].str; val name = songName(song["name"].str)
            val file = if (name == null) null else fetch(id, song["parts"].num.toInt(), name) ?: return@mapNotNull null.also { left++ }
            file?.let { take(context, Uri.fromFile(it)) } ?: null.also { // nothing that can be played here: not again
                file?.parentFile?.deleteRecursively()
                tell { putJsonObject("have") { putJsonArray(id) { add(""); add(1) } }; putJsonArray("gone") { add(id) } }
            }
        }
        android.util.Log.i("rustify", "own files: ${songs.size} told, $done given, ${came.size} came, $left not")
        return Carried(files.songs.map { it.id }.toSet(), came, done > 0 && left == 0)
    }

    private fun InputStream.piece(): ByteArray { val all = ByteArray(PIECE); var n = 0; while (n < PIECE) { val more = read(all, n, PIECE - n); if (more < 0) break; n += more }; return all.copyOf(n) }
    private fun give(id: String, file: Uri): Boolean = runCatching {
        context.contentResolver.openInputStream(file)!!.use { source ->
            var n = 0
            while (true) {
                val bytes = source.piece()
                if (bytes.isEmpty()) return@use n > 0
                if (again { http.newCall(piece(id, n).put(bytes.toRequestBody()).build()).execute().use { it.code } } != 200) return@use false
                n++
            }
            @Suppress("UNREACHABLE_CODE") false
        }
    }.getOrDefault(false)

    private fun fetch(id: String, parts: Int, name: String): File? {
        val file = File(context.filesDir, "songs/$id/$name").also { it.parentFile?.mkdirs() }; val sum = MessageDigest.getInstance("SHA-256")
        val whole = runCatching { file.outputStream().use { to ->
            (0 until parts).all { n -> again { http.newCall(piece(id, n).build()).execute().use { if (it.code == 200) it.body.bytes() else ByteArray(0) } }?.takeIf { it.isNotEmpty() }?.let { to.write(it); sum.update(it) } != null }
        } }.getOrDefault(false)
        if (whole && sum.digest().take(16).joinToString("") { "%02x".format(it) } == id) return file
        file.parentFile?.deleteRecursively(); return null
    }
}

/** Files that came from elsewhere and were taken out of the list. */
fun tidySongs(context: Context, files: Files) { val here = files.songs.map { it.id }.toSet(); File(context.filesDir, "songs").listFiles()?.filter { it.name !in here }?.forEach { it.deleteRecursively() } }
