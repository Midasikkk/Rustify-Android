package rustify.phone

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

@Serializable data class Word(val from: Long, val text: String)
/** A line that is sung; without words it is a pause. */
@Serializable data class Line(val from: Long, val to: Long, val words: List<Word>) { val text get() = words.joinToString("") { it.text } }
/** The words of a song: [timed] lines, else [plain] ones, else there are none. */
@Serializable data class Lyrics(val timed: List<Line> = emptyList(), val plain: List<String> = emptyList()) { val missing get() = timed.isEmpty() && plain.isEmpty() }

private const val PAUSE = 4000L // without words, that are shown as a pause

/** "[01:02.50][02:00.00]words": the lines with their times, in the order of the times. */
fun parseLrc(text: String): List<Word> = text.lines().flatMap { line ->
    var rest = line.trim()
    val times = mutableListOf<Long>()
    while (rest.startsWith("[") && ']' in rest) {
        val (m, s) = rest.substring(1, rest.indexOf(']')).split(":", limit = 2).takeIf { it.size == 2 } ?: break
        times += (m.toLongOrNull() ?: break) * 60_000 + ((s.toDoubleOrNull() ?: break) * 1000).roundToLong()
        rest = rest.substringAfter(']').trimStart()
    }
    times.map { Word(it, rest.trim()) }
}.sortedBy { it.from }

/** Lines that only have a beginning. */
fun timed(lines: List<Word>): List<Line> = lines.mapIndexed { i, l -> Line(l.from, lines.getOrNull(i + 1)?.from ?: (l.from + 5000), if (l.text.isEmpty() || l.text == "♪") emptyList() else listOf(l)) }

/** Puts a line without words where nobody sings for long, and makes one of several. */
fun withPauses(lines: List<Line>): List<Line> {
    val all = mutableListOf<Line>()
    for (line in lines) {
        val end = all.lastOrNull()?.to ?: 0
        if (line.from >= end + PAUSE) all += Line(end, line.from, emptyList())
        val last = all.lastOrNull()
        if (last != null && last.words.isEmpty() && line.words.isEmpty()) all[all.lastIndex] = last.copy(to = line.to) else all += line
    }
    return all
}

private fun scalar(text: String): String {
    val t = text.trim()
    if (t.length >= 2 && t.startsWith("'") && t.endsWith("'")) return t.substring(1, t.length - 1).replace("''", "'")
    if (t.startsWith("\"")) return runCatching { Json.parseToJsonElement(t).jsonPrimitive.content }.getOrElse { t.trim('"') }
    return t
}

/** The lines and words of a "lyricsfile", the format of LRCLIB with a time for every word. It is always written in the same way, so a few rules do. */
fun parseWords(file: String): List<Line> {
    class Row { var from = 0L; var to = 0L; val words = mutableListOf<Word>(); var inWords = false }
    val rows = mutableListOf<Row>()
    var inside = false
    for (text in file.lines()) {
        if (!text.startsWith(" ") && !text.startsWith("-")) { inside = text.startsWith("lines:"); continue }
        if (!inside) continue
        if (text.startsWith("- ")) rows += Row()
        val row = rows.lastOrNull() ?: continue
        val key = text.trimStart(' ', '-').substringBefore(':', "").ifEmpty { continue }
        val value = text.substringAfter(':')
        val number = value.trim().toLongOrNull()
        when {
            key == "words" && !row.inWords -> { row.inWords = true; row.words.clear() }
            key == "text" -> row.words += Word(row.from, scalar(value))
            key == "start_ms" && !row.inWords -> if (number != null) { row.from = number; row.words.replaceAll { it.copy(from = number) } }
            key == "end_ms" && !row.inWords -> row.to = number ?: 0
            key == "start_ms" -> if (number != null && row.words.isNotEmpty()) row.words[row.words.lastIndex] = row.words.last().copy(from = number)
        }
    }
    return rows.map { r ->
        val words = r.words.filter { it.text.isNotEmpty() }
        Line(r.from, max(r.to, r.from), if (words.joinToString("") { it.text }.trim() == "♪") emptyList() else words)
    }.sortedBy { it.from }
}

private fun JsonElement.text(key: String) = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull ?: ""

/** The best of the found texts: with a time for every word, then for every line, then without times; never of a version with another length. */
fun choose(found: List<JsonElement>, seconds: Double): Lyrics {
    fun away(v: JsonElement) = v.text("duration").toDoubleOrNull()?.let { abs(it - seconds) } ?: Double.MAX_VALUE
    val near = found.filter { away(it) <= 3.0 }.sortedBy { away(it) }
    near.filter { it.text("hasWordSync") == "true" && away(it) <= 2.0 }.map { parseWords(it.text("lyricsfile")) }.find { l -> l.any { it.words.size > 1 } }?.let { return Lyrics(withPauses(it)) }
    val lines = near.map { away(it) to parseLrc(it.text("syncedLyrics")) }.filter { it.second.isNotEmpty() }
    agreed(lines)?.let { return Lyrics(withPauses(timed(lines[it].second))) }
    return Lyrics(plain = near.map { it.text("plainLyrics") }.find { it.isNotBlank() }?.lines() ?: emptyList())
}

/** Of several versions of the times the one that most others confirm: a version that somebody has made for another cut of the song stands alone. */
private fun agreed(all: List<Pair<Double, List<Word>>>): Int? {
    val first = all.firstOrNull()?.first ?: return null
    fun same(a: List<Word>, b: List<Word>): Boolean {
        val times = b.groupBy({ it.text }, { it.from })
        val apart = a.filter { it.text.isNotEmpty() }.mapNotNull { l -> times[l.text]?.minOf { abs(it - l.from) } }.sorted()
        return apart.isNotEmpty() && apart[apart.size / 2] < 300
    }
    return all.indices.filter { all[it].first <= first + 1.0 }.maxByOrNull { n -> all.count { same(all[n].second, it.second) } }
}

/** The line that is shown as the sung one: a little before it begins, so that it stands in its place in time. */
fun currentLine(lines: List<Line>, ms: Long) = lines.indexOfLast { it.from <= ms + 260 }

/** How far a word is sung (0 to 1). A word is over when it was sung, also when the next one comes much later. */
fun sung(line: Line, n: Int, ms: Long): Float {
    val word = line.words[n]
    val next = max(line.words.getOrNull(n + 1)?.from ?: line.to, word.from + 60)
    val letters = word.text.count { it.isLetterOrDigit() }.coerceAtLeast(1)
    val to = minOf(next, word.from + max(letters * 150L, 280L))
    return ((ms - word.from).toFloat() / (to - word.from)).coerceIn(0f, 1f)
}
