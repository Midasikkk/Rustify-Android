package rustify.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.*
import android.net.Uri
import android.os.PowerManager
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

/** The list of the user's own files, and how the address of one begins; after it stands what the file is known by on all devices. */
const val MINE = "rustify:local"
private const val MARK = "$MINE:"
private const val THERE = "rustify:there:"

/** An own file: where it lies, and its name without the ending. */
@Immutable @Serializable data class Mine(val track: Track, val file: String, val stem: String) { val id get() = track.uri.removePrefix(MARK) }
/** How a file is called on the computer and what cover it has there; [uri] if it is one that stands in Spotify's own playlists. */
@Immutable @Serializable data class Dress(val uri: String = "", val file: String = "", val ms: Long = 0, val name: String = "", val artist: String = "", val cover: String = "")

/** [at]: the number of the last change on the server that is known here; [sent]: the files that it knows to be here, nothing if it was never told. */
@Immutable @Serializable data class Files(val songs: List<Mine> = emptyList(), val looks: Map<String, Dress> = emptyMap(), val at: Long = 0, val sent: Set<String>? = null) {
    /** What is new for the server, and what is gone. */
    fun untold(): Pair<List<Mine>, Set<String>> = songs.filter { it.id !in sent.orEmpty() } to sent.orEmpty() - songs.map { it.id }.toSet()
    private fun looks(mine: Mine) = looks[mine.id] ?: looks.values.find { alike(it.file, mine.stem) && it.ms > 0 && abs(it.ms - mine.track.ms) < 2000 }

    /** The song as the user wants it to be shown. */
    fun dress(track: Track): Track {
        if (!track.local) return track
        val mine = of(track)
        val look = looks.values.find { it.uri == track.uri } ?: mine?.let(::looks) ?: looks.values.find { mine == null && it.file.isNotEmpty() && (alike(it.file, track.name) || alike(it.file, "${track.by} - ${track.name}")) }
        val cover = look?.cover?.ifEmpty { null } ?: mine?.track?.cover ?: track.cover
        val new = if (look == null) track else track.copy(name = look.name, artists = if (look.artist.isEmpty()) emptyList() else listOf(Named(look.artist)))
        return new.copy(cover = cover, coverLarge = cover, ms = mine?.track?.ms?.takeIf { it > 0 } ?: track.ms)
    }
    fun dress(list: Tracks) = if (list.tracks.none { it.local }) list else list.copy(tracks = list.tracks.map(::dress))
    val list get() = dress(Tracks(MINE, "Локальные треки", tracks = songs.map { it.track })).let { l -> l.copy(cover = l.tracks.lastOrNull { it.cover.isNotEmpty() }?.cover ?: "") }

    /** The file of a song. Spotify names a file by its tags, and by the name of the file when it has none. */
    fun of(track: Track): Mine? = when {
        !track.local -> null
        track.uri.startsWith(MARK) -> songs.find { it.track.uri == track.uri }
        else -> looks.entries.find { it.value.uri == track.uri }?.let { (id, _) -> songs.find { it.id == id } }
            ?: songs.find { alike(it.stem, track.name) || alike(it.stem, "${track.by} - ${track.name}") }
            ?: songs.find { alike(it.track.name, track.name) && (track.artists.isEmpty() || alike(it.track.by, track.by)) }
    }
    fun has(track: Track) = of(track) != null
    /** What the computer plays, with its files as they stand in the lists here ([rows]), or else as the computer calls them. */
    fun dress(there: There, rows: List<Track>): There {
        fun known(track: Track): Track {
            val mine = songs.find { it.id == track.uri.removePrefix(THERE) } ?: return track
            return dress(rows.find { it.local && of(it) == mine } ?: track.copy(uri = mine.track.uri))
        }
        return there.copy(now = there.now.copy(track = there.now.track?.let(::known)), before = there.before.map(::known), next = there.next.map(::known))
    }
    /** How the computer is told of a song: a file by what is in it. */
    fun calledThere(track: Track) = if (track.uri.startsWith(THERE)) track.uri else of(track)?.let { THERE + it.id } ?: track.uri
}
private fun alike(a: String, b: String) = a.trim().equals(b.trim(), true)

/** A file without tags is often called "artist - title". */
fun named(title: String, artist: String, stem: String): Pair<String, String> = when {
    title.isNotBlank() -> title.trim() to artist.trim()
    artist.isBlank() && " - " in stem -> stem.substringAfter(" - ").trim() to stem.substringBefore(" - ").trim()
    else -> stem.trim() to artist.trim()
}

/** Reads what the user has chosen; the file stays where it is. Nothing if it is no music. */
fun take(context: Context, file: Uri): Mine? = runCatching {
    val all = context.contentResolver
    val own = file.scheme == "file" // it came from another device
    if (!own) all.takePersistableUriPermission(file, Intent.FLAG_GRANT_READ_URI_PERMISSION) // or else it could not be opened any more after the next start
    val stem = if (own) File(file.path!!).nameWithoutExtension else all.query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty().substringBeforeLast('.')
    val sum = MessageDigest.getInstance("SHA-256")
    all.openInputStream(file)!!.use { val part = ByteArray(1 shl 16); while (true) { val n = it.read(part); if (n < 0) break; sum.update(part, 0, n) } }
    val id = sum.digest().take(16).joinToString("") { "%02x".format(it) }
    val tags = MediaMetadataRetriever()
    try {
        tags.setDataSource(context, file)
        fun tag(what: Int) = tags.extractMetadata(what).orEmpty()
        val ms = tag(MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull() ?: return null
        val (name, artist) = named(tag(MediaMetadataRetriever.METADATA_KEY_TITLE), tag(MediaMetadataRetriever.METADATA_KEY_ARTIST), stem)
        val cover = tags.embeddedPicture?.let { picture(context, id, it) } ?: ""
        Mine(Track(MARK + id, name, if (artist.isEmpty()) emptyList() else listOf(Named(artist)), Named(tag(MediaMetadataRetriever.METADATA_KEY_ALBUM)), cover, cover, ms, local = true, addedAt = java.time.Instant.now().toString().take(19) + "Z"), file.toString(), stem)
    } finally { tags.release() }
}.onFailure { android.util.Log.i("rustify", "file: $it") }.getOrNull()

private fun picture(context: Context, name: String, bytes: ByteArray): String {
    val file = File(context.filesDir, "pictures/$name.jpg").also { it.parentFile?.mkdirs() }
    file.writeBytes(bytes); return "file://" + file.path
}

/** The picture of a file, for [Curve]. It takes a second or two. */
fun loudness(context: Context, file: Uri): String? = runCatching {
    val source = MediaExtractor(); source.setDataSource(context, file, null)
    val track = (0 until source.trackCount).first { source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
    source.selectTrack(track)
    val format = source.getTrackFormat(track); val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
    try {
        codec.configure(format, null, null, 0); codec.start()
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var meter = Meter(format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        val info = MediaCodec.BufferInfo(); var fed = false; var began = false
        while (true) {
            if (!fed) codec.dequeueInputBuffer(5000).let { n -> if (n >= 0) {
                val size = source.readSampleData(codec.getInputBuffer(n)!!, 0)
                if (size < 0) { codec.queueInputBuffer(n, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { codec.queueInputBuffer(n, 0, size, source.sampleTime, 0); source.advance() }
            } }
            val n = codec.dequeueOutputBuffer(info, 5000)
            if (n == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && !began) { channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT); meter = Meter(codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)) }
            if (n < 0) continue
            began = true
            val sound = codec.getOutputBuffer(n)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
            while (sound.remaining() >= channels) { var sum = 0; repeat(channels) { sum += sound.get() }; meter.add(sum / channels / 32768f) }
            codec.releaseOutputBuffer(n, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        meter.letters().takeIf { it.length > 1 }
    } finally { codec.release(); source.release() }
}.onFailure { android.util.Log.i("rustify", "picture: $it") }.getOrNull()

/** What the server tells of the files: the changes since the last time, a part of them at once. The covers become files. */
fun Files.told(context: Context, answer: JsonElement): Files {
    val at = answer["files"]["at"].num
    val new = (answer["files"]["looks"] as? JsonObject).orEmpty().filterKeys { Regex("[0-9a-f]{32}").matches(it) }.mapValues { (id, l) ->
        if (l !is JsonObject) null else {
            val cover = runCatching { Base64.decode(l["cover"].str, Base64.URL_SAFE) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { picture(context, "$id-$at", it) } ?: ""
            Dress(l["uri"].str, l["file"].str, l["ms"].num, l["name"].str, l["artist"].str, cover)
        }
    }
    val looks = (looks + new).mapNotNull { (id, l) -> l?.let { id to it } }.toMap()
    return copy(looks = looks, at = maxOf(this.at, at))
}

/** Plays an own file with what Android has for it. Everything on the main thread. `held`: something else on the phone wants to be heard, or it may go on. */
class Sound(private val context: Context, private val ended: () -> Unit, private val broken: () -> Unit, private val held: (Boolean) -> Unit) {
    private var player: MediaPlayer? = null
    private var ready = false; private var wanted = false; private var waits = false
    private var from = 0L
    private val audio = context.getSystemService(AudioManager::class.java)
    private val kind = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(kind).setOnAudioFocusChangeListener { what ->
        when (what) {
            AudioManager.AUDIOFOCUS_GAIN -> if (waits) { waits = false; held(false) }
            AudioManager.AUDIOFOCUS_LOSS -> { waits = false; if (wanted) held(true) }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (wanted) { held(true); waits = true }
        }
    }.build()
    /** The headphones were pulled out. */
    private val unplugged = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { if (wanted) held(true) } }
    private var listens = false
    val loaded get() = player != null
    val at get() = if (ready) player?.currentPosition?.toLong() ?: from else from

    fun play(file: Uri, ms: Long) {
        drop(); from = ms; wanted = true; waits = false
        if (!listens) { context.registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)); listens = true }
        val new = MediaPlayer(); player = new
        new.setOnPreparedListener { ready = true; if (from > 0) it.seekTo(from, MediaPlayer.SEEK_CLOSEST); if (wanted) go() }
        new.setOnCompletionListener { if (player === new && ready) ended() }
        new.setOnErrorListener { _, what, more -> android.util.Log.i("rustify", "sound: $what $more"); if (player === new) { stop(); broken() }; true }
        try { new.setAudioAttributes(kind); new.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK); new.setDataSource(context, file); new.prepareAsync() }
        catch (e: Exception) { android.util.Log.i("rustify", "sound: $e"); stop(); broken() }
    }
    private fun go() { if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) player?.start() else held(true) }
    fun resume() { wanted = true; waits = false; if (ready) go() }
    fun pause() { wanted = false; waits = false; if (ready) player?.pause() }
    fun seek(ms: Long) { from = ms; if (ready) player?.seekTo(ms, MediaPlayer.SEEK_CLOSEST) }
    private fun drop() { player?.release(); player = null; ready = false }
    fun stop() { wanted = false; waits = false; drop(); audio.abandonAudioFocusRequest(focus); if (listens) { context.unregisterReceiver(unplugged); listens = false } }
}
