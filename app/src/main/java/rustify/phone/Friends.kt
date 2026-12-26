package rustify.phone

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.*
import kotlin.math.abs

/** Somebody else with Rustify, and the song they play or have played last. `at`: the time of the clock when it was at `ms`. */
@Immutable
data class Friend(val id: String, val name: String, val cover: String, val track: Track?, val playing: Boolean, val ms: Long, val at: Long,
    /** They listen together with this user. */
    val withMe: Boolean = false) {
    private val end get() = at + maxOf((track?.ms ?: 0) - ms, 0)
    fun plays(now: Long) = playing && now < end + 10_000
    /** Since when nothing plays. */
    val since get() = if (playing) end else at
}
@Immutable data class Circle(val code: String = "", val owner: Boolean = false, val all: List<Friend> = emptyList(), val lost: Boolean = false, val devices: Int = 0, val cut: Long = 0, val file: Long = 0, val todo: Boolean = false, val there: There? = null)
/** What Rustify on the computer plays, and what stands beside it there: in [before] the nearest comes first. [stamp]: the number of this message; [mixes]: the ones of Spotify that are known there. */
@Immutable data class There(val stamp: Long, val now: Now, val before: List<Track>, val next: List<Track>, val mixes: List<Card> = emptyList()) {
    val all get() = before.asReversed() + listOfNotNull(now.track) + next
}

/** What the friends were told last. */
data class Told(val song: String, val playing: Boolean, val start: Long, val with: String? = null) {
    companion object {
        /** What has to be told: another song, a pause, another place in the song. What only lies there since the start of the program is no news. */
        fun news(now: Now, clock: Long, wall: Long, old: Told?, with: String? = null): Told? {
            val track = now.track ?: return null
            val new = Told(track.uri, now.playing, if (now.playing) wall - now.position(clock) else 0, with)
            return new.takeIf { if (old == null) it.playing else old.song != it.song || old.playing != it.playing || old.with != it.with || abs(old.start - it.start) > 3000 }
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
    val uri = if ((isOf(t.uri, "track") || isOf(t.uri, "episode")) && !t.local) t.uri else "" // an episode can be heard together too
    return Track(uri, t.name.take(300), t.artists.take(10).map { named(it, "artist") }, named(t.album, "album"), picture(t.cover), picture(t.coverLarge), t.ms.coerceIn(0, 86_400_000), t.explicit, playable = uri.isNotEmpty())
}

/** The computer wants every field to be there. */
private val whole = Json { encodeDefaults = true }
fun songFor(now: Now, clock: Long, with: String? = null): JsonElement {
    val track = now.track ?: return JsonNull
    var song = whole.encodeToJsonElement(Track.serializer(), harmless(track)).jsonObject
    if (with != null) song = JsonObject(song + ("with" to JsonPrimitive(with))) // the server passes it on as a part of the song
    return buildJsonObject { put("track", song.toString()); put("length", track.ms); put("ms", now.position(clock)); put("playing", now.playing) }
}
/** How the server calls the person with this key. */
fun idOf(key: String) = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(16).joinToString("") { "%02x".format(it) }

/** Songs from the user's own computer; a file there has a name instead of an address. */
fun there(row: JsonElement?, clock: Long): There? {
    fun song(it: JsonElement?) = runCatching { json.decodeFromJsonElement(Track.serializer(), it!!) }.getOrNull()?.let { t -> harmless(t).let { if (Regex("rustify:there:[0-9a-f]{32}").matches(t.uri)) it.copy(uri = t.uri, local = true, playable = true) else it } }?.takeIf { it.uri.isNotEmpty() }
    val track = song(row["song"]) ?: return null
    val playing = row["playing"].yes; val ms = row["ms"].num
    val now = Now(track, playing, if (playing) ms + row["ago"].num else ms, clock, row["shuffle"].yes, Repeat.entries.find { it.name == row["repeat"].str } ?: Repeat.Off, row["context"].str)
    return There(row["at"].num, now, row["prev"].list.mapNotNull(::song), row["next"].list.mapNotNull(::song),
        row["mixes"].list.take(24).map { Card(it["uri"].str, it["name"].str.take(300), cover = it["cover"].str.takeIf(::isPicture) ?: "") }.filter { isOf(it.uri, "playlist") && isMade(it.uri) })
}

fun circle(answer: JsonElement, wall: Long, clock: Long = 0, me: String = ""): Circle {
    val all = answer["friends"].list.map { f ->
        val track = runCatching { json.decodeFromString(Track.serializer(), f["track"].str) }.getOrNull()?.let(::harmless)?.takeIf { it.name.isNotEmpty() }
        Friend(f["id"].str, f["name"].str.take(60), f["cover"].str.takeIf(::isPicture) ?: "", track, track != null && f["playing"].yes, f["ms"].num, wall - f["ago"].num, me.isNotEmpty() && runCatching { Json.parseToJsonElement(f["track"].str)["with"].str == me }.getOrDefault(false))
    }
    return Circle(answer["code"].str, answer["owner"].yes, all, devices = answer["devices"].num.toInt(), cut = answer["cut"].num, file = answer["file"].num, todo = answer["todo"].yes, there = there(answer["row"], clock))
}
/** The cuts in an answer, as far as they are ones. */
fun cutsIn(answer: JsonElement): Map<String, List<Cut>> = (answer["cuts"] as? JsonObject).orEmpty().filterKeys { isOf(it, "track") }.mapValues { (_, all) -> all.list.map { Cut(it[0].num, it[1].num) }.filter { it.from in 0 until it.to } }
fun cutsFor(songs: Collection<String>, of: (String) -> List<Cut>) = buildJsonObject { for (s in songs) putJsonArray(s) { of(s).forEach { c -> addJsonArray { add(c.from); add(c.to) } } } }
/** Who listens now is first, and nobody changes the place because of a new song. */
fun Circle.mates(now: Long) = all.sortedWith(compareBy({ !it.plays(now) }, { it.name.lowercase() }, { it.id }))
/** "K7M29QXP4T" as "K7M29-QXP4T". */
fun code(code: String) = if (code.length > 5) code.take(5) + "-" + code.drop(5) else code
