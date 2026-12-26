package rustify.phone

import kotlinx.serialization.json.*

/** What stands under the lines of the lyrics: how a line in foreign letters is read, and what it means. The same rules as on the computer. */
private const val PART = 480 // bytes in one question; the service takes 500

private fun kana(c: Char) = c in '\u3041'..'\u30ff'
private fun han(c: Char) = c in '\u4e00'..'\u9fff' || c == '々'
private fun cyrillic(c: Char) = c in '\u0400'..'\u052f'
/** Letters of the Latin alphabet with all their signs, and everything that is no letter. */
private fun plain(c: Char) = !c.isLetter() || c < '\u0250' || c in '\u1e00'..'\u1eff'

/** How the lines are read, for a reader who knows Latin letters and, if [russian], the Russian ones. Empty where nothing has to be said. [letters] writes a text in other letters, by the names of ICU. */
fun readings(lines: List<String>, russian: Boolean, letters: (way: String, text: String) -> String?): List<String> {
    val inJapan = lines.any { line -> line.any(::kana) }
    return lines.map { line ->
        if (line.all { plain(it) || russian && cyrillic(it) }) return@map ""
        // in a Japanese song the signs from China must not be read as in China: they stay as they are
        val way = if (inJapan && line.any { kana(it) || han(it) }) "Katakana-Latin; Hiragana-Latin" else "Any-Latin"
        letters(way, line)?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }?.joinToString(" ")?.takeIf { it != line }.orEmpty()
    }
}

/** The service takes no more today (`limit`), or does not answer. */
class Refusal(val limit: Boolean) : Exception()

/** The different lines that have to be translated, in parts that fit into one question. */
fun parts(lines: List<String>, russian: Boolean): List<List<String>> {
    val parts = mutableListOf<MutableList<String>>()
    fun size(all: List<String>) = all.sumOf { it.toByteArray().size + 1 }
    for (line in lines.map { it.trim() }.filter { it.toByteArray().size <= PART && it.any(Char::isLetter) && !(russian && it.all { c -> !c.isLetter() || cyrillic(c) }) }.distinct()) {
        val last = parts.lastOrNull()
        if (last != null && size(last) + line.toByteArray().size <= PART) last += line else parts += mutableListOf(line)
    }
    return parts
}

/** What the lines mean in Russian or English; empty where the line is in that language already. [ask] puts one question and gives the code and the answer. */
fun meanings(lines: List<String>, russian: Boolean, ask: (words: String, to: String) -> Pair<Int, String>): List<String> {
    val to = if (russian) "ru" else "en"
    val known = HashMap<String, String>()
    for (part in parts(lines, russian)) {
        val (code, text) = ask(part.joinToString("\n"), to)
        val answer = runCatching { Json.parseToJsonElement(text) }.getOrDefault(JsonNull)
        if (code == 429 || answer["quotaFinished"].yes || answer["responseStatus"].num == 429L) throw Refusal(true)
        val data = answer["responseData"]
        if (data["detectedLanguage"].str.startsWith(to)) continue
        val said = data["translatedText"].str
        // two languages that are the same are refused with a number of their own
        if (said.isEmpty() || code != 200) { if (code == 200 || code == 403) continue else throw Refusal(false) }
        val rows = said.split('\n').map { it.trim() }
        if (rows.size == part.size) part.zip(rows).filter { (a, b) -> !a.equals(b, true) }.forEach { (a, b) -> known[a] = b }
    }
    return lines.map { known[it.trim()].orEmpty() }
}

/** What stands under each line, by the line: its reading, and below that its meaning. */
fun under(lines: List<String>, readings: List<String>, meanings: List<String>): Map<String, String> =
    lines.indices.associate { lines[it] to listOfNotNull(readings.getOrNull(it)?.ifEmpty { null }, meanings.getOrNull(it)?.ifEmpty { null }).joinToString("\n") }.filterValues { it.isNotEmpty() }
