package rustify.phone

import kotlinx.serialization.Serializable
import kotlin.math.*

/** A part of a song that the user does not want to hear, in milliseconds. */
@Serializable data class Cut(val from: Long, val to: Long)

const val SHORTEST = 500L
private const val BEGIN = 1500L // when a song has just begun, it is told a moment later
private const val EARLY = 60L // it takes a moment until Spotify has jumped

/** The cut that begins now. Whoever jumps into the middle of one wants to hear it, so it has to be entered from before; `before` null: the song has just begun, or is not heard from before a part at its beginning. */
fun entered(cuts: List<Cut>, before: Long?, at: Long): Cut? = cuts.find { at + EARLY >= it.from && at < it.to && (if (before == null) it.from < BEGIN else before < it.from) }

/** Milliseconds until the next cut begins. */
fun waitFor(cuts: List<Cut>, at: Long): Long? = cuts.mapNotNull { (it.from - at - EARLY).takeIf { w -> w >= 0 } }.minOrNull()

/** Adds a cut; the ones that touch become one. */
fun added(cuts: List<Cut>, cut: Cut): List<Cut> {
    val all = mutableListOf<Cut>()
    for (c in (cuts + cut).sortedWith(compareBy({ it.from }, { it.to }))) {
        val last = all.lastOrNull()
        if (last != null && c.from <= last.to) all[all.lastIndex] = last.copy(to = maxOf(last.to, c.to)) else all += c
    }
    return all
}

/** The nearest mark, if it is not farther than [reach]; the ends of the song are marks too. */
fun snap(marks: List<Long>, length: Long, ms: Long, reach: Long): Long = (marks + listOf(0L, length)).minBy { abs(it - ms) }.takeIf { abs(it - ms) <= reach } ?: ms

/** The part of the song around a moment; ten seconds while no parts are known. */
fun partAt(marks: List<Long>, length: Long, ms: Long): Cut =
    if (marks.isEmpty()) Cut((ms - 5000).coerceAtLeast(0), (ms + 5000).coerceAtMost(length))
    else Cut(marks.filter { it <= ms }.maxOrNull() ?: 0, marks.filter { it > ms }.minOrNull() ?: length)

/** Guesses the parts by the lyrics: pauses, and lines that come again (the chorus). */
fun marksOf(lines: List<Line>): List<Long> {
    val texts = lines.map { it.text.trim().lowercase() }
    val counts = texts.groupingBy { it }.eachCount()
    val again = texts.map { it.isNotEmpty() && counts.getValue(it) > 1 }
    val marks = mutableListOf<Long>()
    for (i in 1 until lines.size) {
        val new = lines[i].words.isEmpty() != lines[i - 1].words.isEmpty() || again[i] != again[i - 1]
        if (new && lines[i].from >= (marks.lastOrNull() ?: 0) + 8000) marks += lines[i].from
    }
    return marks
}

/** How a song sounds, as it was heard on some computer or read from a file: its length, where its parts begin, and a letter for every tenth of a second, from '0' (silence) to 'o'. */
@Serializable data class Curve(val ms: Long = 0, val marks: List<Long> = emptyList(), val loud: String = "") {
    /** The loudest moment between two times, 0 to 1; 0 if it is not known. */
    fun level(from: Float, to: Float): Float {
        var most = 0
        for (i in (from / 100).toInt().coerceAtLeast(0) until min(ceil(to / 100).toInt(), loud.length)) most = max(most, loud[i] - '0')
        return most / 63f
    }
}

/** Makes such letters from sound: how strong every five milliseconds are, and of those the loudest in a tenth of a second. The same scale as on the computer. */
class Meter(rate: Int) {
    private val grain = rate / 200f
    private var sum = 0f; private var many = 0; private var end = grain; private var place = 0; private var n = 0; private var most = 0
    private val out = StringBuilder()
    fun add(sound: Float) {
        sum += sound * sound; many++; place++
        if (place >= end) {
            most = max(most, ((10 * log10((sum / many).coerceAtLeast(1e-12f)) + 42) * 6.6f).coerceIn(1f, 255f).toInt()); sum = 0f; many = 0; end += grain
            if (++n == 20) { out.append('0' + most / 4); n = 0; most = 0 }
        }
    }
    fun letters() = (if (n > 0) out.toString() + ('0' + most / 4) else out.toString())
}

/** What the phone itself has heard of a song so far: a letter for every tenth of a second, a space where nothing was heard. Only the loudness is kept, never the sound. */
class Heard(val ms: Long, kept: String = "") {
    private val loud = CharArray(ceil(ms / 100f).toInt()) { kept.getOrElse(it) { ' ' } }
    private var last = -9
    /** `level`: decibels below the loudest that there can be. */
    fun hear(at: Long, level: Float) {
        val n = Math.floorDiv(at, 100L).toInt(); if (n !in loud.indices) return
        val letter = '0' + (((level + 42) * 6.6f).coerceIn(1f, 255f) / 4).toInt()
        for (i in (if (n - last in 1..5) last + 1 else n)..n) loud[i] = letter
        last = n
    }
    fun kept() = String(loud)
    /** Measured against its loudest moment: how loud the phone is set says nothing about the song. */
    fun picture(): Curve? {
        val most = (loud.maxOrNull() ?: ' ') - '0'; if (most <= 0) return null
        return Curve(ms, loud = String(CharArray(loud.size) { if (loud[it] <= '0') '0' else '0' + (loud[it] - '0' + LOUDEST - most).coerceIn(0, 63) }))
    }
}
private const val LOUDEST = 54 // the loudest moment of most songs in the pictures of the computer

/** The part of the song that the picture shows, in milliseconds. */
data class Span(val from: Float, val to: Float) {
    val wide get() = max(to - from, 1f)
    fun at(part: Float): Long = (from + part.coerceIn(0f, 1f) * wide).roundToLong()
    fun part(ms: Float) = (ms - from) / wide
    /** How far a button moves an end: the nearer the picture, the finer. */
    val step get() = if (wide <= 3000) 1L else if (wide <= 30_000) 10L else 100L
    /** Nearer (`by` above 1) or farther; what is at `part` of the picture goes to `to`. */
    fun zoom(by: Float, part: Float, length: Long, to: Float = part) = shown(from + part * wide, to, wide / by, length)
    /** The same width with this moment in the middle, or at least as near as four seconds. */
    fun look(ms: Long, length: Long) = shown(ms.toFloat(), 0.5f, wide, length)
    fun near(ms: Long, length: Long) = shown(ms.toFloat(), 0.5f, min(wide, 4000f), length)
    fun has(ms: Long) = ms.toFloat() in from..to
    companion object {
        private const val CLOSEST = 700f
        private fun shown(ms: Float, part: Float, wide: Float, length: Long): Span {
            val w = wide.coerceIn(min(CLOSEST, length.toFloat()), length.toFloat())
            val from = (ms - part * w).coerceIn(0f, length - w)
            return Span(from, from + w)
        }
    }
}
