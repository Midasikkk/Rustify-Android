package rustify.phone

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The language of the program; whoever draws words with [tr] is drawn anew when it changes. */
var english by mutableStateOf(false)

fun tr(ru: String, en: String) = if (english) en else ru

/** "1 трек", "2 трека", "5 треков". */
fun many(n: Int, one: String, few: String, more: String, en: String, ens: String) = "$n " + when {
    english -> if (n == 1) en else ens
    n % 10 == 1 && n % 100 != 11 -> one
    n % 10 in 2..4 && n % 100 !in 12..14 -> few
    else -> more
}

fun time(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** "1:02,4" */
fun exact(ms: Long): String = "%d:%02d%s%03d".format(ms / 60_000, ms / 1000 % 60, tr(",", "."), ms % 1000)
fun tenths(ms: Long): String { val t = (ms + 50) / 100; return "%d:%02d%s%d".format(t / 600, t / 10 % 60, tr(",", "."), t % 10) }

fun long(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes >= 60) tr("${minutes / 60} ч. ${minutes % 60} мин.", "${minutes / 60} h ${minutes % 60} min") else tr("$minutes мин.", "$minutes min")
}

/** How long ago something was. */
fun ago(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> tr("только что", "just now")
        minutes < 60 -> tr("$minutes мин. назад", "${minutes}m ago")
        minutes < 1440 -> tr("${minutes / 60} ч. назад", "${minutes / 60}h ago")
        else -> tr("${minutes / 1440} дн. назад", "${minutes / 1440}d ago")
    }
}
