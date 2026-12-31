package rustify.phone

/** The night sky, worked out from the clock in the same way as on the computer and over Discord. */
private val PERIODS = longArrayOf(3000, 4000, 5000, 6000, 4500, 5500)
private val TWINKLES = arrayOf(floatArrayOf(1f, 0f, 0f, 0f, 1f, 1f), floatArrayOf(1f, 1f, 0f, 0f, 0f, 1f), floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f), floatArrayOf(0f, 0f, 1f, 1f, 1f, 0f))
const val SHOOTING = 6

/** The same "random" number as in the other programs. */
fun chance(a: Long, b: Long, c: Long): Double {
    var h = 2166136261L.toInt()
    fun mix(k: Long) { h = (h xor k.toInt()) * 16777619; h = (h xor (h ushr 13)) * 1540483477; h = h xor (h ushr 15) }
    mix(a); mix(b); mix(c)
    return (h.toLong() and 0xffffffffL) / 4294967296.0
}

/** Same three depths and clock as the desktop snowfall. */
class Flake(i: Long) {
    private val depth = chance(11, i, 0)
    val radius = if (depth < 0.5) 2f else if (depth < 0.85) 3f else 5f
    val light = if (depth < 0.5) 0.55f else if (depth < 0.85) 0.75f else 0.9f
    val x = chance(11, i, 1)
    val phase = chance(11, i, 2)
    val period = (if (depth < 0.5) 24 else if (depth < 0.85) 17 else 12) * (0.85 + 0.3 * chance(11, i, 3))
    val sway = 4 + 5 * chance(11, i, 4)
    val far = 8 + 20 * chance(11, i, 5)
}

/** How bright the glows of a group are. */
fun twinkle(group: Int, time: Long): Float {
    val phase = time % 5000 / 1000f
    val step = phase.toInt()
    return TWINKLES[group][step] + (TWINKLES[group][step + 1] - TWINKLES[group][step]) * (phase - step)
}

/** Where a shooting star is: x, y and how bright. It flies down to the left over the whole height and fades over the last 15 %. */
fun shooting(i: Int, time: Long, width: Float, height: Float, out: FloatArray) {
    val flight = time + i * 700L
    val n = flight / PERIODS[i]
    val part = (flight % PERIODS[i]).toFloat() / PERIODS[i]
    val at = chance(i.toLong(), n, 1).toFloat()
    val top = chance(i.toLong(), n, 0) < 0.75
    // on a narrow screen the start is spread over the way that crosses it
    val x = if (top) (width + height * 0.6f) * (1 - 0.9f * at) else width
    val y = if (top) 0f else height * 0.5f * at
    out[0] = x - height * part; out[1] = y + height * part; out[2] = ((1 - part) / 0.15f).coerceAtMost(1f)
}
