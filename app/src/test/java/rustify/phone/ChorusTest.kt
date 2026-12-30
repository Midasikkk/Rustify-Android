package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class ChorusTest {
    private fun line(from: Long, text: String) = Line(from * 1000, (from + 3) * 1000, listOf(Word(from * 1000, text)))

    @Test fun `the chorus is what is sung again and loud`() {
        val lines = listOf(line(10, "quiet again"), line(13, "something once"), line(20, "Dynasty"), line(23, "we are here"), line(26, "once more only"), line(40, "quiet again"), line(50, "DYNASTYYY"), line(53, "We are here!"))
        val loud = IntArray(80) { if (it in 20..25 || it in 50..55) 220 else 100 }
        assertEquals(20_000L to 26_000L, chorus(lines, loud))
        // the name sung over and over at the end is not the chorus: more lines that come back elsewhere are
        val outro = listOf(line(10, "trash bag"), line(13, "throw them away"), line(16, "flies are buzzing"), line(40, "verse"), line(60, "trash bag"), line(63, "throw them away"), line(66, "flies are buzzing"), line(90, "trash bag"), line(93, "trash bag"), line(96, "trash bag"), line(99, "trash bag"))
        assertEquals(10_000L to 19_000L, chorus(outro, IntArray(0)))
        // without words: the loudest stretch, but only if it stands out
        assertEquals(60_000L to 75_000L, chorus(emptyList(), IntArray(120) { if (it in 60 until 75) 200 else 100 }))
        assertNull(chorus(emptyList(), IntArray(120) { 150 }))
        assertNull(chorus(lines.take(2), IntArray(0)))
    }

    @Test fun `a picture tells how loud its seconds are`() {
        assertEquals(listOf(40, 1, 80), Curve(2500, loud = ":".repeat(10) + "0".repeat(10) + "D".repeat(5)).seconds().toList())
    }
}
