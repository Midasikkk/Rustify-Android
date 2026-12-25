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
}
