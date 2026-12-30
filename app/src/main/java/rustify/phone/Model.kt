package rustify.phone

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val LIKED = "liked"
/** An episode that is heard to its end. */
const val OVER = -1L
private fun titleOf(uri: String, name: String) = when (uri) { LIKED -> tr("Любимые треки", "Liked Songs"); MINE -> tr("Локальные треки", "Local tracks"); FINDS -> tr("Находки", "Finds"); else -> name }

@Immutable @Serializable
data class Named(val name: String = "", val uri: String = "")

/** The names in JSON are those of the client on the computer: friends send songs to each other in this form. */
@Immutable @Serializable
data class Track(
    val uri: String = "", val name: String = "", val artists: List<Named> = emptyList(), val album: Named = Named(),
    val cover: String = "", @SerialName("cover_large") val coverLarge: String = "",
    val ms: Long = 0, val explicit: Boolean = false, val local: Boolean = false, val playable: Boolean = true,
    @SerialName("added_by") val addedBy: String = "", @SerialName("added_at") val addedAt: String = "", val released: String = "",
    /** How much of an episode was heard, in milliseconds, or [OVER]. */
    val heard: Long = 0,
) {
    val episode get() = uri.startsWith("spotify:episode:")
    /** Where an episode goes on; from the beginning when it was hardly begun or is nearly over. */
    val resume get() = heard.takeIf { it > 5000 && it < ms - 15_000 } ?: 0
    val by get() = artists.joinToString(", ") { it.name }
    /** Only its name is known: so the public page of a mix tells it. */
    val bare get() = !local && album.uri.isEmpty()
}

/** A playlist, an album, a mix or the liked songs. */
@Immutable @Serializable
data class Tracks(
    val uri: String = "", val name: String = "", val kind: String = "", val about: String = "", val cover: String = "", val by: String = "",
    val mine: Boolean = false, val snapshot: String = "", val tracks: List<Track> = emptyList(),
    /** How many episodes a podcast has; only the newest ones are asked for at first. */
    val total: Int = 0,
) { val title get() = titleOf(uri, name) }

/** Something with a cover that can be opened. */
@Immutable @Serializable
data class Card(val uri: String = "", val name: String = "", val below: String = "", val cover: String = "", val year: String = "", val round: Boolean = false, val owner: String = "") {
    val title get() = titleOf(uri, name)
}

@Immutable @Serializable
data class Shelves(
    val heard: List<Card> = emptyList(), val recent: List<Track> = emptyList(), val artists: List<Card> = emptyList(),
    val albums: List<Card> = emptyList(), val top: List<Track> = emptyList(), val mixes: List<Card> = emptyList(),
    /** Artists that sound like the own ones, found anew every [day]. */
    val fresh: List<Card> = emptyList(), val day: String = "",
    /** New albums of the own artists, and the day on which they were looked for. */
    val released: List<Card> = emptyList(), val asked: String = "",
    /** When the albums, artists and favourites were asked for. */
    val seldom: Long = 0,
) {
    /** Keeps the mixes that Spotify has made for the user, so that they are found again when they were not played for long. */
    fun keepMixes(cards: List<Card>): Shelves {
        val new = cards.filter { isMade(it.uri) && it.name.isNotEmpty() && listOf("Top ", "Viral ", "Топ", "Лучшие").none { c -> it.name.startsWith(c) } }
        return copy(mixes = (new + mixes).distinctBy { it.uri }.sortedWith(compareBy({ rank(it.uri) }, { it.name })).take(24))
    }
}

@Immutable data class Found(val words: String = "", val tracks: List<Track> = emptyList(), val artists: List<Card> = emptyList(), val albums: List<Card> = emptyList(), val lists: List<Card> = emptyList(), val shows: List<Card> = emptyList(),
    /** From where Spotify has more, 0 for no more: of songs, artists, albums, playlists, podcasts. Not the number that is shown, some come empty. */
    val more: List<Int> = List(5) { 0 })
/** The kinds of results as Spotify names them, in the order of [Found.more]. */
val KINDS = listOf("track", "artist", "album", "playlist", "show")
/** With the further ones of one kind; what comes twice is kept once. */
fun Found.plus(new: Found, kind: Int) = copy(tracks = (tracks + new.tracks).distinctBy { it.uri }, artists = (artists + new.artists).distinctBy { it.uri }, albums = (albums + new.albums).distinctBy { it.uri },
    lists = (lists + new.lists).distinctBy { it.uri }, shows = (shows + new.shows).distinctBy { it.uri }, more = more.mapIndexed { n, from -> if (n == kind) new.more[n] else from })
/** An artist: their songs that are heard most, and their albums. */
@Immutable data class Band(val card: Card, val songs: List<Track> = emptyList(), val albums: List<Card> = emptyList())
@Immutable data class Tops(val artists: List<Card> = emptyList(), val tracks: List<Track> = emptyList())
@Immutable data class Device(val id: String, val name: String, val kind: String, val active: Boolean)

@Serializable enum class Repeat { Off, All, One }

/** What plays: the song was at [ms] when the clock was at [at]. */
@Immutable @Serializable
data class Now(val track: Track? = null, val playing: Boolean = false, val ms: Long = 0, val at: Long = 0, val shuffle: Boolean = false, val repeat: Repeat = Repeat.Off, val context: String = "") {
    fun position(clock: Long): Long = (if (playing) ms + (clock - at) else ms).coerceIn(0, track?.ms?.takeIf { it > 0 } ?: Long.MAX_VALUE)
}

/** Whether Spotify itself has come to the end of a list: it stops near the end of the last song and leaves that song or goes back to its beginning.
 *  A pause from outside (headset, call, the Spotify app) stays where it is and is none. */
fun ranOut(old: Now, new: Now, clock: Long): Boolean {
    val track = old.track ?: return false
    val heard = new.track ?: return false
    return old.playing && !new.playing && old.position(clock) + 5000 >= track.ms && (heard.uri != track.uri || new.ms < 1000)
}

/** The numbers of the songs in a playlist, as the Spotify app counts them; they hold for the playlist as it was with this [snapshot]. */
@Serializable class Rows(val snapshot: String = "", val at: Map<String, Int> = emptyMap())
fun rowsOf(snapshot: String, uris: List<String>) = Rows(snapshot, uris.withIndex().reversed().associate { it.value to it.index })

/** The songs of a list as Spotify plays them; `at` are its numbers of the rows of a playlist, without which its order is not known. */
fun inOrder(list: Tracks, at: Map<String, Int>?): List<Track> = when {
    list.uri == LIKED -> view(list, Order.Added, "")
    ":album:" in list.uri || ":show:" in list.uri -> list.tracks
    at != null -> list.tracks.filter { it.uri in at }.distinctBy { it.uri }.sortedBy { at[it.uri] }
    else -> emptyList()
}
/** The song on one side of another. */
fun besides(all: List<Track>, uri: String, around: Boolean, side: Int): Track? {
    val at = all.indexOfFirst { it.uri == uri }
    if (at < 0 || all.size < 2) return null
    return all.getOrNull(at + side) ?: if (around) all[(at + side).mod(all.size)] else null
}

enum class Order(val ru: String, val en: String) {
    Own("Свой порядок", "Custom order"), Added("По дате добавления", "Date added"), Name("По названию", "Title"),
    Artist("По исполнителю", "Artist"), Album("По альбому", "Album"), Length("По длительности", "Duration"), Plays("По прослушиваниям", "Plays"),
}

/** The rows of a list that fit the words, in the order that is wanted. */
fun view(list: Tracks, order: Order, words: String, plays: (String) -> Int = { 0 }): List<Track> {
    val w = words.trim().lowercase()
    val rows = if (w.isEmpty()) list.tracks else list.tracks.filter { w in it.name.lowercase() || w in it.by.lowercase() || w in it.album.name.lowercase() }
    return when (order) {
        Order.Own -> rows
        Order.Added -> rows.asReversed().sortedByDescending { it.addedAt }
        Order.Name -> rows.sortedBy { it.name.lowercase() }
        Order.Artist -> rows.sortedBy { it.by.lowercase() }
        Order.Album -> rows.sortedBy { it.album.name.lowercase() }
        Order.Length -> rows.sortedBy { it.ms }
        Order.Plays -> rows.sortedByDescending { plays(it.uri) }
    }
}

/** The row `from` goes to the place `to`. */
fun Tracks.moved(from: Int, to: Int) = copy(snapshot = "", tracks = tracks.toMutableList().apply { add(to, removeAt(from)) })
/** The address of something that everybody can open. */
fun linkOf(uri: String) = "https://open.spotify.com/" + uri.removePrefix("spotify:").replace(':', '/')

/** What Spotify calls a list when it is played. */
fun contextOf(uri: String, me: String) = if (uri == LIKED) "spotify:user:$me:collection" else uri
/** Where the copies of a song are in a list. */
fun Tracks.places(uri: String) = tracks.indices.filter { tracks[it].uri == uri }
/** The list as the user has changed it. Without its snapshot it is asked for again. */
fun Tracks.without(uri: String) = copy(snapshot = "", tracks = tracks.filter { it.uri != uri })
fun Tracks.with(track: Track, places: List<Int>) = copy(snapshot = "", tracks = tracks.toMutableList().apply { places.forEach { add(it.coerceIn(0, size), track) } })

fun listUri(context: String) = if (context.endsWith(":collection")) LIKED else context

/** A song and what is around it: the numbers of the rows. */
fun canStart(context: String) = context == LIKED || context.startsWith(MIX) || listOf("playlist", "album", "artist").any { context.startsWith("spotify:$it:") }

/** Puts what is known of the same songs from elsewhere in the place of bare ones. */
fun fill(tracks: List<Track>, known: Iterable<Track>): List<Track> {
    if (tracks.none { it.bare }) return tracks
    val full = known.filter { !it.bare && it.cover.isNotEmpty() }.associateBy { it.uri }
    return tracks.map { t -> if (t.bare) full[t.uri]?.copy(playable = t.playable, addedAt = "", addedBy = "") ?: t else t }
}

/** One thing that was opened or played from the search; a song is kept whole, so that it can be played again. */
@Serializable @Immutable data class Opened(val card: Card, val track: Track? = null)
fun Track.opened() = Opened(Card(uri, name, by, cover), this)
/** It moves to the front of the last ones, which are few and each there once. */
fun remembered(all: List<Opened>, one: Opened) = (listOf(one) + all.filter { it.card.uri != one.card.uri }).take(10)
/** How a result looks among the last ones: also an artist or an album that is only named by a song of the results. */
fun Found.card(uri: String): Card? = (artists + albums + lists + shows).find { it.uri == uri } ?: tracks.firstNotNullOfOrNull { t ->
    if (t.album.uri == uri) Card(uri, t.album.name, cover = t.cover) else t.artists.find { it.uri == uri }?.let { Card(uri, it.name, cover = t.cover, round = true) }
}
