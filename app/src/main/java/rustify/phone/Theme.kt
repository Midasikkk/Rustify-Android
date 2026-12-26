package rustify.phone

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** Colours of a theme, the same as on the computer. */
@Immutable @Serializable
data class Theme(val key: String, val ru: String, val en: String, val skyTop: Int, val skyBottom: Int, val text: Int, val subtext: Int, val button: Int, val card: Int, val row: Int, val stars: Boolean = true) {
    /** The colours that can be chosen. */
    val colours get() = listOf(skyTop, skyBottom, text, subtext, button, card)
    fun with(n: Int, c: Int) = when (n) { 0 -> copy(skyTop = c); 1 -> copy(skyBottom = c); 2 -> copy(text = c); 3 -> copy(subtext = c); 4 -> copy(button = c); else -> copy(card = c) }
}
/** What the user has made begins so. */
const val OWN_THEME = "own "
private val KEYS = listOf("sky_top", "sky_bottom", "text", "subtext", "button", "card", "row")

/** A theme in the form of the computer: one `key = value` in a line, `;` starts a remark. What is missing is taken from the starry night. Null: it is none. */
fun themeOf(file: String, name: String): Theme? {
    val all = HashMap<String, Int>(); var stars = true
    for (line in file.removePrefix("\uFEFF").lines().map { it.substringBefore(';').trim() }) {
        if (line.isEmpty()) continue
        val key = line.substringBefore('=').trim(); val value = line.substringAfter('=', "").trim()
        if (key == "stars") { stars = value != "off"; continue }
        if (key !in KEYS) return null
        all[key] = value.removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16) ?: return null
    }
    if (all.isEmpty()) return null
    val base = THEMES[0]
    fun of(key: String, old: Int) = all[key] ?: old
    return Theme(OWN_THEME + name, name, name, of("sky_top", base.skyTop), of("sky_bottom", base.skyBottom), of("text", base.text), of("subtext", base.subtext), of("button", base.button), of("card", base.card), of("row", base.row), stars)
}

private const val CODE = "rustify:theme:"
/** The theme in one line that can be sent to anybody, the same as on the computer: seven colours, the stars, the name. */
fun themeCode(t: Theme, name: String) = CODE + listOf(t.skyTop, t.skyBottom, t.text, t.subtext, t.button, t.card, t.row).joinToString("") { "%06x".format(it) } + (if (t.stars) "1" else "0") + ":" + name
/** Finds such a line in what was copied, also with other words around it. */
fun themeFromCode(text: String): Theme? {
    val line = text.substringAfter(CODE, "").lineSequence().first()
    val numbers = line.substringBefore(':', "")
    if (!Regex("[0-9a-fA-F]{42}[01]").matches(numbers)) return null
    val name = line.substringAfter(':').trim().take(40)
    val c = IntArray(7) { numbers.substring(it * 6, it * 6 + 6).toInt(16) }
    return Theme("", name, name, c[0], c[1], c[2], c[3], c[4], c[5], c[6], numbers[42] == '1')
}

val THEMES = listOf(
    Theme("night", "Звёздная ночь", "Starry night", 0x000000, 0x142b44, 0xffffff, 0xadb5bd, 0xfff3c4, 0x152238, 0x8fbcff),
    Theme("candy", "Сахарная вата", "Cotton candy", 0xff71b2, 0x509be1, 0xffffff, 0xfff4f4, 0xd3e9ff, 0x9f45b0, 0xffd1f5),
    Theme("forest", "Лес", "Forest", 0x000000, 0x14442b, 0xffffff, 0xadb5bd, 0xc4c6ff, 0x011502, 0x7fd6a4),
    Theme("galaxy", "Галактика", "Galaxy", 0x00076f, 0xb133c9, 0xffe4f2, 0xffffff, 0xfff3c4, 0x9f45b0, 0xe3a8ff),
    Theme("orange", "Апельсин", "Orange", 0x000000, 0xe69138, 0xffffff, 0xffffff, 0xfbe39b, 0xc37728, 0xffc07a),
    Theme("sky", "Небо", "Sky", 0x1e48a9, 0x62cff4, 0xffffff, 0x040a18, 0xfff3c4, 0x6b94f5, 0xffffff),
    Theme("sunrise", "Рассвет", "Sunrise", 0xffae41, 0xf83d41, 0xffffff, 0xe0e0e0, 0xfff3c4, 0xc49c48, 0xffe08a),
    Theme("violet", "Фиалка", "Violet", 0x000000, 0x36175c, 0xffffff, 0xb8b2c4, 0xd3bcff, 0x0c0218, 0xb48cf0),
)

/** The starting window whose colour is the nearest to the middle of this sky; Android wants a ready style for it. */
fun startOf(theme: Theme): Int {
    fun Theme.middle(at: Int) = (skyTop shr at and 255) + (skyBottom shr at and 255)
    return when (THEMES.minBy { ready -> listOf(16, 8, 0).sumOf { val far = ready.middle(it) - theme.middle(it); far * far } }.key) {
        "candy" -> R.style.Night_Candy; "forest" -> R.style.Night_Forest; "galaxy" -> R.style.Night_Galaxy; "orange" -> R.style.Night_Orange; "sky" -> R.style.Night_Sky; "sunrise" -> R.style.Night_Sunrise; "violet" -> R.style.Night_Violet
        else -> R.style.Night
    }
}
