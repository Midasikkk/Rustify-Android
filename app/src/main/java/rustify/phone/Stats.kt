package rustify.phone

/** What was listened to on this phone: every song is a line in `plays.txt`. Counted as on the computer. */
private const val LEAST = 30_000L // milliseconds that make a play of a song whose length is not known; else most of it has to be heard

/** A song that was skipped before its end was not listened to; the very end of one may be left out. */
fun most(heard: Long, length: Long) = heard * 5 >= length * 4

/** `at`: seconds since 1970; `ms`: how long it was heard. */
data class Entry(val at: Long, val ms: Long, val counts: Boolean, val track: Track) {
    constructor(track: Track, ms: Long, at: Long) : this(at, ms, if (track.ms > 0) most(ms, track.ms) else ms >= LEAST, track)
    fun line() = listOf(at.toString(), ms.toString(), if (counts) "1" else "0", track.uri, track.name, track.by, track.album.uri, track.coverLarge.ifEmpty { track.cover })
        .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ') } + "\n"
    companion object {
        fun parse(line: String): Entry? {
            val f = line.split('\t'); if (f.size < 8) return null
            val uri = f[3]
            return Entry(f[0].toLongOrNull() ?: return null, f[1].toLongOrNull() ?: return null, f[2] == "1",
                Track(uri, f[4], listOf(Named(f[5], "")), Named("", f[6]), f[7], f[7], local = ":local:" in uri))
        }
    }
}

/** How often every song was played. */
fun playsIn(lines: Sequence<String>): Map<String, Int> {
    val plays = HashMap<String, Int>()
    for (line in lines) { val f = line.split('\t'); if (f.size > 3 && f[2] == "1") plays.merge(f[3], 1, Int::plus) }
    return plays
}

/** The spans that the profile offers: how many days (0: all), and in how many bars. */
val SPANS = listOf(7 to 7, 30 to 30, 365 to 12, 0 to 12)
data class Summary(val ms: Long = 0, val plays: Int = 0, val songs: Int = 0, val tracks: List<Pair<Track, Int>> = emptyList(), val artists: List<Pair<String, Int>> = emptyList(), val bars: List<Long> = emptyList())

/** `beside`: the time of this phone against the one of Greenwich, in seconds. */
fun sum(lines: Sequence<String>, span: Int, now: Long, beside: Long): Summary {
    val (days, count) = SPANS[span]
    fun day(at: Long) = Math.floorDiv(at + beside, 86_400L)
    val today = day(now)
    val all = lines.mapNotNull(Entry::parse).toList()
    // whole days, today is the last one
    val first = if (days > 0) today + 1 - days else minOf(all.firstOrNull()?.let { day(it.at) } ?: today, today + 1 - count)
    val long = maxOf(today + 1 - first, 1)
    var ms = 0L; var plays = 0
    val bars = LongArray(count)
    class Heard(var track: Track, var plays: Int = 0, var ms: Long = 0)
    val tracks = LinkedHashMap<String, Heard>(); val artists = LinkedHashMap<String, Heard>()
    for (e in all) {
        if (day(e.at) !in first..today) continue
        ms += e.ms; if (e.counts) plays++
        bars[((day(e.at) - first) * count / long).toInt()] += e.ms
        for (name in e.track.by.split(", ").filter { it.isNotEmpty() }) artists.getOrPut(name) { Heard(e.track) }.let { if (e.counts) it.plays++; it.ms += e.ms }
        tracks.getOrPut(e.track.uri) { Heard(e.track) }.let { it.track = e.track; if (e.counts) it.plays++; it.ms += e.ms }
    }
    val most = tracks.values.filter { it.plays > 0 }.sortedWith(compareByDescending<Heard> { it.plays }.thenByDescending { it.ms }.thenBy { it.track.name })
    val who = artists.entries.filter { it.value.plays > 0 }.sortedWith(compareByDescending<Map.Entry<String, Heard>> { it.value.plays }.thenBy { it.key })
    return Summary(ms, plays, most.size, most.take(5).map { it.track to it.plays }, who.take(5).map { it.key to it.value.plays }, bars.toList())
}

/** A song that is being listened to. It is looked at only when something happens, so the time between two looks is counted. */
class Spell(val track: Track, private var at: Long, private var looked: Long) {
    var ms = 0L; private set
    private var playing = true
    /** A new look: [position] in the song, [now] the clock. `false`: this one is over, another song plays or the same one from its beginning. */
    fun goes(uri: String, position: Long, playing: Boolean, now: Long): Boolean {
        // never more than what was left of the song: nobody has seen what happened meanwhile
        val since = if (this.playing) (now - looked).coerceIn(0, (track.ms - at).coerceAtLeast(0) + 5000) else 0
        ms += since
        if (uri != track.uri || position < 5000 && track.ms > 20_000 && at + since + 10_000 > track.ms) return false
        at = position; looked = now; this.playing = playing
        return true
    }
    fun entry(wall: Long) = if (ms >= 5000) Entry(track, ms, wall / 1000) else null
}
