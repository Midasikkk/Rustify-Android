package rustify.phone

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

const val FINDS = "rustify:finds"

/** New songs of the mixes that were heard to the end or once more: the user may want them. The newest first; `no`: what was taken out. */
@Serializable @Immutable data class Finds(val tracks: List<Track> = emptyList(), val no: List<String> = emptyList()) {
    fun list() = Tracks(FINDS, "Находки", "Плейлист", cover = cover, tracks = tracks, total = tracks.size)
    val cover get() = tracks.firstOrNull()?.run { coverLarge.ifEmpty { cover } } ?: ""
    /** With a new song of a mix, unless it is one already or was taken out. */
    fun with(track: Track, day: String) = if (track.local || track.episode || track.uri in no || tracks.any { it.uri == track.uri }) this else copy(tracks = (listOf(track.copy(addedAt = day)) + tracks).take(200))
    fun without(uri: String) = Finds(tracks.filter { it.uri != uri }, (no - uri + uri).takeLast(500))
    /** What the user has meanwhile is no find any more. */
    fun sifted(had: Set<String>) = if (tracks.none { it.uri in had }) this else copy(tracks = tracks.filter { it.uri !in had })
}

/** Whether a song that was heard for so long seems to please: to the end, or counted more than once. */
fun likedIt(length: Long, heard: Long, plays: Int) = length > 0 && (heard >= length / 10 * 9 || plays > 1 && heard >= length / 2)
