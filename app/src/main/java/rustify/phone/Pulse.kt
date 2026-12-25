package rustify.phone

import android.media.audiofx.Visualizer
import android.util.Log
import kotlin.math.*

const val BANDS = 9 // over a half of the light, the other half mirrors it

/** The strength of every frequency of `size` samples. */
class Fourier(private val size: Int) {
    private val cos = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
    private val sin = FloatArray(size / 2) { -sin(2 * PI * it / size).toFloat() }
    private val shape = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
    private val re = FloatArray(size)
    private val im = FloatArray(size)
    private val shift = 32 - size.countTrailingZeroBits()
    val strength = FloatArray(size / 2)
    fun look(sound: FloatArray) {
        for (i in 0 until size) { val j = Integer.reverse(i) ushr shift; re[i] = sound[j] * shape[j]; im[i] = 0f }
        var half = 1
        while (half < size) {
            for (start in 0 until size step half * 2) for (i in 0 until half) {
                val n = i * (size / 2 / half); val a = start + i; val b = a + half
                val x = re[b] * cos[n] - im[b] * sin[n]; val y = re[b] * sin[n] + im[b] * cos[n]
                re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y
            }
            half *= 2
        }
        for (i in strength.indices) strength[i] = hypot(re[i], im[i])
    }
}

/** Follows the sound as Rustify on the computer does: every part is measured against its own loudest moments of late, so quiet songs move the light too. */
class Follower(private val rate: Int, size: Int) {
    private val fourier = Fourier(size)
    private val hertz = rate.toFloat() / size
    private val last = size / 2 - 1
    private val peaks = FloatArray(BANDS + 1)
    val bands = FloatArray(BANDS)
    var bass = 0f; private set
    var turn = 0f; private set
    /** For how many seconds nothing was heard. */
    var silent = 0f; private set

    private fun part(from: Float, to: Float): Float {
        val a = (from / hertz).roundToInt().coerceIn(1, last); val b = (to / hertz).roundToInt().coerceIn(1, last)
        var sum = 0f; for (i in a..b) sum += fourier.strength[i] * fourier.strength[i]
        return sqrt(sum / (b - a + 1))
    }
    private fun edge(n: Int) = 60 * (4000f / 60).pow(n / BANDS.toFloat())
    fun follow(sound: FloatArray, time: Float) {
        var loud = 0f; for (s in sound) loud = max(loud, abs(s))
        silent = if (loud < 0.012f) silent + time else 0f // eight bits tell nothing about less
        fourier.look(sound)
        for (n in 0..BANDS) {
            val now = if (n == BANDS) part(40f, 130f) else part(edge(n), edge(n + 1))
            if (silent == 0f) peaks[n] = max(peaks[n] * exp(-time / 7), max(now, 0.4f))
            val to = if (silent > 0) 0f else ((now / peaks[n] - 0.2f) / 0.8f).coerceIn(0f, 1f).pow(1.3f)
            val level = if (n == BANDS) bass else bands[n]
            val new = level + (to - level) * (1 - exp(-time / if (to > level) 0.028f else 0.17f))
            if (n == BANDS) bass = new else bands[n] = new
        }
        turn = (turn + time * 0.16f) % (2 * PI.toFloat())
    }
    /** How strong the sound is at an angle, 0 to 1: its parts go around one half of the circle and back over the other. */
    fun strength(angle: Float): Float {
        val half = abs((angle + turn).mod(2 * PI.toFloat()) / PI.toFloat() - 1) * (BANDS - 1)
        val n = half.toInt(); val t = half - n
        fun at(i: Int): Float { val k = abs(i); return bands[if (k > BANDS - 1) 2 * (BANDS - 1) - k else k] }
        val a = at(n - 1); val b = at(n); val c = at(n + 1); val d = at(n + 2)
        return (b + 0.5f * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a)))).coerceIn(0f, 1f)
    }
}

/** Listens to what the phone plays while the player is open: sixty times a second for the light, if there is one, and ten times for `loud`, which is told the decibels. The sound itself is not kept. */
class Pulse(private val loud: (Float) -> Unit) {
    @Volatile var follower: Follower? = null; private set
    @Volatile private var thread: Thread? = null
    fun start(light: Boolean) {
        if (thread != null) return
        thread = Thread({ runCatching { listen(light) }.onFailure { Log.i("rustify", "the light cannot hear: $it") }; follower = null }, "pulse").apply { isDaemon = true; start() }
    }
    fun stop() { thread = null }
    private fun listen(light: Boolean) {
        val ear = Visualizer(0) // 0: everything that the phone plays
        try {
            ear.captureSize = 1024.coerceIn(Visualizer.getCaptureSizeRange()[0], Visualizer.getCaptureSizeRange()[1])
            val bytes = ByteArray(ear.captureSize); val sound = FloatArray(bytes.size)
            val new = Follower(ear.samplingRate / 1000, bytes.size)
            ear.measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
            ear.enabled = true
            if (light) follower = new
            val measured = Visualizer.MeasurementPeakRms()
            var before = System.nanoTime(); var told = before
            while (thread == Thread.currentThread()) {
                Thread.sleep(if (light) 16 else 100)
                if (System.nanoTime() - told > 95_000_000) { told = System.nanoTime(); if (ear.getMeasurementPeakRms(measured) == Visualizer.SUCCESS && measured.mRms > -9600) loud(measured.mRms / 100f) }
                if (!light) continue
                if (ear.getWaveForm(bytes) != Visualizer.SUCCESS) continue
                for (i in bytes.indices) sound[i] = ((bytes[i].toInt() and 0xff) - 128) / 128f
                val at = System.nanoTime(); new.follow(sound, ((at - before) / 1e9f).coerceAtMost(0.1f)); before = at
            }
        } finally { ear.release() }
    }
}
