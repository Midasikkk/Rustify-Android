package rustify.phone

import kotlin.math.abs

/** Listening together with a friend: this Rustify plays what theirs plays, at the same place. The same rules as on the computer. */
private const val OFF = 1500L // milliseconds that nobody minds

/** What has to be done to hear the same. [Wait]: nothing of theirs can be heard now. */
sealed interface Step {
    data object Fine : Step; data object Wait : Step
    data class Go(val ms: Long) : Step; data class Start(val ms: Long) : Step; data class To(val ms: Long) : Step
}

/** `asked`: the song that was started for them, and when it began there. `now` is the time of the wall clock, as [Friend.at]. */
fun step(friend: Friend, song: String, ms: Long, playing: Boolean, now: Long, asked: Pair<String, Long>?): Step {
    val track = friend.track?.takeIf { friend.plays(now) && it.uri.isNotEmpty() } ?: return if (playing) Step.Wait else Step.Fine
    val place = friend.ms + (now - friend.at).coerceAtLeast(0)
    if (place + 3000 > track.ms) return Step.Fine // the next one is told in a moment
    val new = asked == null || asked.first != track.uri || abs(asked.second - (friend.at - friend.ms)) > 3000
    if (song != track.uri) return if (new) Step.Start(place) else Step.Fine
    if (!playing) return if (!new) Step.Fine else if (ms + 5000 < track.ms) Step.Go(place) else Step.Start(place)
    return if (abs(ms - place) > OFF) Step.To(place) else Step.Fine
}
