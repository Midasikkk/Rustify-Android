package rustify.phone

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.*
import kotlin.math.abs

/** Somebody else with Rustify, and the song they play or have played last. `at`: the time of the clock when it was at `ms`. */
@Immutable
data class Friend(val id: String, val name: String, val cover: String, val track: Track?, val playing: Boolean, val ms: Long, val at: Long) {
    private val end get() = at + maxOf((track?.ms ?: 0) - ms, 0)
    fun plays(now: Long) = playing && now < end + 10_000
    /** Since when nothing plays. */
    val since get() = if (playing) end else at
}
@Immutable data class Circle(val code: String = "", val owner: Boolean = false, val all: List<Friend> = emptyList(), val lost: Boolean = false, val devices: Int = 0, val cut: Long = 0, val file: Long = 0)

/** What the friends were told last. */
data class Told(val song: String, val playing: Boolean, val start: Long) {
    companion object {
        /** What has to be told: another song, a pause, another place in the song. What only lies there since the start of the program is no news. */
        fun news(now: Now, clock: Long, wall: Long, old: Told?): Told? {
            val track = now.track ?: return null
            val new = Told(track.uri, now.playing, if (now.playing) wall - now.position(clock) else 0)
            return new.takeIf { if (old == null) it.playing else old.song != it.song || old.playing != it.playing || abs(old.start - it.start) > 3000 }
        }
    }
}

private val HOST = Regex("https://[A-Za-z0-9.-]+\\.(scdn\\.co|spotifycdn\\.com)/.*")
fun isPicture(address: String) = HOST.matches(address)
private fun isOf(uri: String, kind: String) = Regex("spotify:$kind:[A-Za-z0-9]+").matches(uri)

/** What comes was written by others: only addresses of Spotify stay in it. */
fun harmless(t: Track): Track {
    fun named(n: Named, kind: String) = Named(n.name.take(300), if (isOf(n.uri, kind)) n.uri else "")
    fun picture(p: String) = if (isPicture(p)) p else ""
    val uri = if (isOf(t.uri, "track") && !t.local) t.uri else ""
    return Track(uri, t.name.take(300), t.artists.take(10).map { named(it, "artist") }, named(t.album, "album"), picture(t.cover), picture(t.coverLarge), t.ms.coerceIn(0, 86_400_000), t.explicit, playable = uri.isNotEmpty())
}

/** The computer wants every field to be there. */
private val whole = Json { encodeDefaults = true }
fun songFor(now: Now, clock: Long): JsonElement {
    val track = now.track ?: return JsonNull
    return buildJsonObject { put("track", whole.encodeToString(Track.serializer(), harmless(track))); put("length", track.ms); put("ms", now.position(clock)); put("playing", now.playing) }
}

fun circle(answer: JsonElement, wall: Long): Circle {
    val all = answer["friends"].list.map { f ->
        val track = runCatching { json.decodeFromString(Track.serializer(), f["track"].str) }.getOrNull()?.let(::harmless)?.takeIf { it.name.isNotEmpty() }
        Friend(f["id"].str, f["name"].str.take(60), f["cover"].str.takeIf(::isPicture) ?: "", track, track != null && f["playing"].yes, f["ms"].num, wall - f["ago"].num)
    }
    return Circle(answer["code"].str, answer["owner"].yes, all, devices = answer["devices"].num.toInt(), cut = answer["cut"].num, file = answer["file"].num)
}
/** The cuts in an answer, as far as they are ones. */
fun cutsIn(answer: JsonElement): Map<String, List<Cut>> = (answer["cuts"] as? JsonObject).orEmpty().filterKeys { isOf(it, "track") }.mapValues { (_, all) -> all.list.map { Cut(it[0].num, it[1].num) }.filter { it.from in 0 until it.to } }
fun cutsFor(songs: Collection<String>, of: (String) -> List<Cut>) = buildJsonObject { for (s in songs) putJsonArray(s) { of(s).forEach { c -> addJsonArray { add(c.from); add(c.to) } } } }
/** Who listens now is first, and nobody changes the place because of a new song. */
fun Circle.mates(now: Long) = all.sortedWith(compareBy({ !it.plays(now) }, { it.name.lowercase() }, { it.id }))
/** "K7M29QXP4T" as "K7M29-QXP4T". */
fun code(code: String) = if (code.length > 5) code.take(5) + "-" + code.drop(5) else code
