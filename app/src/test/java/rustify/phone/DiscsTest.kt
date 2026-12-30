package rustify.phone

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class DiscsTest {
    /** The upper part of the picture has one colour, the rest another. */
    private fun of(part: Int, a: Int, b: Int) = lightOf(IntArray(100 * 100) { if (it < part * 100) a else b })!!.map { (it * 255).toInt() }

    @Test fun `the light has the colour of the cover`() {
        of(70, 0xdc1414, 0xffffff).let { (r, g, b) -> assertTrue("$r $g $b", r >= 195 && g < 50 && b < 50) } // bright red
        of(70, 0x5a0a0c, 0xaa9678).let { (r, g, b) -> assertTrue("$r $g $b", r in 110..149 && g < b && b < 50) } // dark red with some beige is like wine
        of(30, 0xfafafa, 0x0a3cc8).let { (r, g, b) -> assertTrue("$r $g $b", b >= 180 && r < 90 && g < 120) } // mostly blue
        of(88, 0xf0f0f0, 0xe61414).let { (r, g, b) -> assertTrue("$r $g $b", r >= 200 && g >= 180 && b >= 180) } // a red word on white
        of(55, 0xce866e, 0x1e1e1e).let { (r, g, b) -> assertTrue("$r $g $b", r >= 170 && r - b < 50 && g > b) } // pale skin in the dark
        of(12, 0xebe6e1, 0x1a1416).let { c -> assertTrue("$c", c.take(3).all { it in 78..110 } && c[3] < 166) } // black with white letters: a haze
        of(60, 0x0c285a, 0x0a0a0a).let { c -> assertTrue("$c", c[2] >= 180 && c[3] > 242) } // dark, but clearly blue
        // an almost black cover whose shadows lean to yellow
        val dark = lightOf(IntArray(100 * 100) { if (it % 2 == 0) 0x070705 else 0x030302 })!!
        assertTrue(dark.toList().toString(), abs(dark[0] - dark[1]) * 255 < 8 && abs(dark[1] - dark[2]) * 255 < 8 && dark[3] < 0.7f)
        assertNull(lightOf(IntArray(0)))
    }

    @Test fun `the songs beside`() {
        val list = Tracks("spotify:playlist:p", tracks = listOf("a", "b", "c", "d").map { Track(it) })
        val all = inOrder(list, mapOf("d" to 0, "c" to 1, "a" to 2)) // the newest first, as Spotify counts; b is not among them
        assertEquals("dca", all.joinToString("") { it.uri }); assertTrue(inOrder(list, null).isEmpty())
        assertEquals(listOf("a", "d", null, "d", null), listOf(besides(all, "c", false, 1), besides(all, "c", false, -1), besides(all, "a", false, 1), besides(all, "a", true, 1), besides(all, "b", true, 1)).map { it?.uri })
    }

    @Test fun `behind the lyrics a white cover becomes dark and its corners clear`() {
        val white = IntArray(SIDE * SIDE) { -1 }; val black = IntArray(SIDE * SIDE) { 255 shl 24 }; val middle = SIDE / 2 * SIDE + SIDE / 2
        assertEquals(listOf(0xff3e3e3e.toInt(), 0), soften(white, false).let { listOf(it[middle], it[0] ushr 24) })
        assertEquals(0xffcdcdcd.toInt(), soften(black, true)[middle]) // dark words stand on it
    }
}
