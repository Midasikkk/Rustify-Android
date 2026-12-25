package rustify.phone

import kotlin.math.abs

/** Words that name a version of a song, and words that only stand beside them. The same as on the computer. */
private val VERSION = listOf("slowed", "slowd", "slow", "sped", "speed", "speedup", "nightcore", "reverb", "version", "ver", "edit", "remix", "mix", "instrumental", "extended", "remaster", "remastered", "live", "acoustic", "boosted", "loop", "vip", "hardstyle", "jumpstyle", "hardtekk", "phonk", "demo", "cover", "bootleg", "mashup", "версия", "ремикс", "замедленная", "ускоренная")
private val BESIDE = listOf("super", "ultra", "mega", "over", "extra", "up", "down", "viral")
private val GUEST = listOf("feat", "ft", "with")
private val DASHES = listOf(" - ", " – ", " — ", " | ")

private fun wordsOf(text: String): List<String> {
    val all = mutableListOf<String>(); val word = StringBuilder()
    for (c in text.lowercase()) if (c.isLetterOrDigit()) word.append(c) else if (word.isNotEmpty()) { all += word.toString(); word.clear() }
    if (word.isNotEmpty()) all += word.toString()
    return all
}

/** The name of a song without its version, for comparing, and the version as it is written: "FUNK (Slowed)" is "funk" and "Slowed". */
fun version(name: String): Pair<String, String> {
    fun names(text: String) = wordsOf(text).any { it in VERSION }
    var rest = name; val kinds = mutableListOf<String>()
    var from = 0
    while (true) {
        val open = rest.indexOfAny(charArrayOf('(', '['), from); if (open < 0) break
        val close = rest.indexOfAny(charArrayOf(')', ']'), open); if (close < 0) break
        val inner = rest.substring(open + 1, close).trim()
        val guest = wordsOf(inner).firstOrNull() in GUEST
        if (!guest && !names(inner)) { from = close + 1; continue }
        if (!guest) kinds += inner
        rest = rest.replaceRange(open, close + 1, " "); from = open
    }
    while (true) {
        val (at, dash) = DASHES.map { rest.lastIndexOf(it) to it.length }.maxBy { it.first }
        if (at < 0 || !names(rest.substring(at + dash))) break
        kinds.add(0, rest.substring(at + dash).trim()); rest = rest.substring(0, at)
    }
    var core = wordsOf(rest)
    val bare = core.indexOfLast { it !in VERSION.subList(0, 8) && it !in BESIDE } + 1 // "Funk Super Slowed"
    if (bare > 0 && core.drop(bare).any { it in VERSION }) { kinds.add(0, core.drop(bare).joinToString(" ")); core = core.take(bare) }
    if (core.isEmpty()) return name.trim().lowercase() to ""
    return core.joinToString(" ") to kinds.joinToString(", ").lowercase().replaceFirstChar { it.uppercase() }
}

/** The songs of the user's own playlists, so that others can be looked up among them. */
class Own(tracks: Sequence<Track>) {
    private class One(val uri: String, val kind: String, val artists: List<String>)
    private val known = HashMap<String, MutableList<One>>()
    init { val seen = HashSet<String>(); for (t in tracks) if (seen.add(t.uri)) { val (core, kind) = version(t.name); known.getOrPut(core) { ArrayList(1) } += One(t.uri, kind, t.artists.map { it.name.lowercase() }) } }

    private fun plain(kind: String) = kind.filter { it.isLetterOrDigit() }
    /** `null`: it is not there. Empty: this very version is. Else the other versions that are there, "" is the original. */
    fun has(track: Track): List<String>? {
        val (core, kind) = version(track.name)
        val artists = track.artists.map { it.name.lowercase() }
        val same = known[core]?.filter { o -> o.uri == track.uri || o.artists.any { it in artists } } ?: return null
        if (same.any { it.uri == track.uri || plain(it.kind) == plain(kind) }) return emptyList()
        return same.map { it.kind }.distinct().ifEmpty { null }
    }
}

/** Songs that are in the list more than once: the groups, in each the one that was added first at its beginning. */
fun doubles(tracks: List<Track>): List<List<Int>> {
    val groups = mutableListOf<MutableList<Int>>()
    val known = HashMap<String, MutableList<MutableList<Int>>>()
    for ((n, t) in tracks.withIndex()) {
        if (t.uri.isEmpty()) continue
        val same = known.getOrPut(t.name.trim().lowercase() + "\n" + t.by.lowercase()) { ArrayList(1) }
        // another length is another version
        val group = same.find { val first = tracks[it[0]]; first.uri == t.uri || abs(first.ms - t.ms) < 2000 }
        if (group != null) group += n else { val new = mutableListOf(n); same += new; groups += new }
    }
    return groups.filter { it.size > 1 }.map { g -> g.sortedBy { tracks[it].addedAt } }
}

/** The places of these rows in the whole list; the same song may be there twice. */
fun placesOf(all: List<Track>, rows: List<Track>): List<Int> {
    val at = java.util.IdentityHashMap<Track, ArrayDeque<Int>>()
    all.forEachIndexed { n, t -> at.getOrPut(t) { ArrayDeque(1) } += n }
    return rows.map { at[it]?.removeFirstOrNull() ?: -1 }
}

/** Whether version `new` ("0.3.1") comes after `old`. */
fun isNewer(new: String, old: String): Boolean {
    fun parts(v: String): List<Int>? = v.split(".").map { it.toIntOrNull() ?: return null }
    val (a, b) = (parts(new) ?: return false) to (parts(old) ?: return false)
    for (n in 0 until maxOf(a.size, b.size)) { val d = (a.getOrElse(n) { 0 }).compareTo(b.getOrElse(n) { 0 }); if (d != 0) return d > 0 }
    return false
}

/** A song that was taken out, and its place. */
data class Gone(val at: Int, val track: Track)
/** The list without these rows, and what is needed to bring them back. */
fun Tracks.withoutRows(rows: Set<Int>): Pair<Tracks, List<Gone>> = copy(snapshot = "", tracks = tracks.filterIndexed { n, _ -> n !in rows }) to rows.filter { it in tracks.indices }.sorted().map { Gone(it, tracks[it]) }
fun Tracks.withRows(gone: List<Gone>) = copy(snapshot = "", tracks = tracks.toMutableList().apply { gone.forEach { add(it.at.coerceIn(0, size), it.track) } })
/** Rows that follow each other are brought back together: to which place, and what. */
fun runsOf(gone: List<Gone>): List<Pair<Int, List<String>>> {
    val runs = mutableListOf<Pair<Int, MutableList<String>>>()
    for (g in gone) { val last = runs.lastOrNull(); if (last != null && last.first + last.second.size == g.at && last.second.size < 100) last.second += g.track.uri else runs += g.at to mutableListOf(g.track.uri) }
    return runs
}
