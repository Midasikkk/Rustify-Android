package rustify.phone

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class PulseTest {
    private val rate = 44100
    /** What eight bits leave of a tone. */
    private fun part(at: Float, tone: (Float) -> Float) = FloatArray(1024) { (tone(at + it / rate.toFloat()) * 128).roundToInt().coerceIn(-128, 127) / 128f }

    @Test fun `a tone is found at its place`() {
        val f = Fourier(1024); f.look(part(0f) { 0.5f * sin(2 * PI.toFloat() * 1000 * it) })
        assertEquals((1000f * 1024 / rate).roundToInt(), f.strength.indices.maxBy { f.strength[it] })
    }
    @Test fun `the bass follows the drum`() {
        val f = Follower(rate, 1024); val seen = mutableListOf<Pair<Float, Float>>()
        for (n in 0 until 360) { val at = n / 60f; f.follow(part(at, ::drum), 1 / 60f); if (n > 120) seen += (at % 0.47f) to f.bass }
        val hit = seen.filter { it.first in 0.04f..0.12f }.map { it.second }.average(); val rest = seen.filter { it.first > 0.38f }.map { it.second }.average()
        assertTrue("$hit $rest", hit > 0.45 && rest < hit * 0.4)
        assertTrue((0 until 64).all { f.strength(it / 10f) in 0f..1f }); assertEquals(0f, f.silent)
    }
    @Test fun `silence lies down`() {
        val f = Follower(rate, 1024)
        for (n in 0 until 60) f.follow(part(n / 60f, ::drum), 1 / 60f)
        for (n in 0 until 240) f.follow(FloatArray(1024), 1 / 60f)
        assertTrue(f.bass < 0.01f && f.bands.all { it < 0.01f }); assertEquals(4f, f.silent, 0.1f)
    }
    @Test fun `the phone draws what it has heard`() {
        val h = Heard(10_000); assertNull(h.picture())
        for (at in -300L..4900L step 100) h.hear(at, if (at < 2000) -40f else -20f)
        h.hear(7000, -20f); h.hear(7300, -20f); h.hear(12_000, 0f)
        val p = h.picture()!!
        assertEquals(100, p.loud.length); assertTrue(p.level(0f, 1000f) in 0.1f..0.6f)
        assertEquals("the loudest is as high as on the computer", 54 / 63f, p.level(2000f, 4900f), 0.001f)
        assertEquals("not heard yet", 0f, p.level(5000f, 7000f)); assertTrue("a short gap is closed", (70..73).all { p.loud[it] > '0' })
        assertEquals("it goes on from what was kept", p, Heard(10_000, h.kept()).picture())
        val quiet = Heard(10_000); for (at in 0L..4900L step 100) quiet.hear(at, if (at < 2000) -46f + 6 else -26f + 6)
        assertEquals("the volume does not matter", p.level(3000f, 4000f), quiet.picture()!!.level(3000f, 4000f))
    }
}
