package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class StatsTest {
    private fun song(uri: String, artist: String = "X", ms: Long = 200_000) = Track(uri, "name\tof $uri", listOf(Named(artist, "")), Named("", ""), ms = ms)

    @Test fun `lines come back`() {
        val back = Entry.parse(Entry(song("a", ms = 50_000), 40_000, 77).line().trimEnd('\n'))!!
        assertEquals(listOf<Any>(77L, 40_000L, true, "a", "name of a", "X"), listOf(back.at, back.ms, back.counts, back.track.uri, back.track.name, back.track.by))
        assertFalse(Entry(song("a"), 150_000, 0).counts); assertTrue(Entry(song("a"), 160_000, 0).counts)
        assertTrue(Entry(song("a", ms = 0), 30_000, 0).counts); assertFalse(Entry(song("a", ms = 0), 29_000, 0).counts)
        assertNull(Entry.parse("broken"))
    }
    @Test fun `a week is summed`() {
        val now = 100 * 86_400L + 3600 // an hour after midnight
        val text = listOf(Triple("old", 92, 60_000L), Triple("a", 94, 100_000L), Triple("b", 100, 60_000L), Triple("a", 100, 60_000L), Triple("c", 100, 9_000L))
            .joinToString("") { (uri, day, ms) -> Entry(song(uri, if (uri == "b") "Y" else "X, Z", 50_000), ms, day * 86_400L + 60).line() }
        val s = sum(text.lineSequence(), 0, now, 0)
        assertEquals(listOf<Any>(229_000L, 3, 2, listOf(100_000L, 0, 0, 0, 0, 0, 129_000L)), listOf(s.ms, s.plays, s.songs, s.bars))
        assertEquals(listOf("a" to 2, "b" to 1), s.tracks.map { it.first.uri to it.second })
        assertEquals(listOf("X" to 2, "Z" to 2, "Y" to 1), s.artists)
        assertEquals(4, sum(text.lineSequence(), 3, now, 0).plays); assertEquals(0L, sum(emptySequence(), 3, now, 0).ms)
        // three hours to the east the day has begun earlier
        assertEquals(60_000L, sum(sequenceOf(Entry(song("a", ms = 50_000), 60_000, 99 * 86_400L + 79_000).line().trimEnd('\n')), 0, now, 10_800).bars[6])
        assertEquals(mapOf("old" to 1, "a" to 2, "b" to 1), playsIn(text.lineSequence()))
    }
    @Test fun `the time is what was heard, and a song again is another play`() {
        var spell = Spell(song("a"), 0, 1000)
        assertTrue(spell.goes("a", 50_000, false, 51_000)) // paused after 50 s
        assertTrue(spell.goes("a", 50_000, true, 900_000)) // much later it goes on
        assertFalse(spell.goes("b", 0, true, 960_000)); assertEquals(110_000L, spell.ms)
        spell = Spell(song("a"), 0, 0)
        assertFalse("from its beginning again", spell.goes("a", 100, true, 200_000)); assertEquals(200_000L, spell.ms)
        spell = Spell(song("a"), 0, 0)
        assertTrue("somebody only went back", spell.goes("a", 90_000, true, 1000) && spell.goes("a", 0, true, 2000))
        assertNull(spell.entry(0))
        assertFalse(spell.goes("b", 0, true, 90_000_000)); assertEquals("nobody saw the night", 207_000L, spell.ms)
    }
}
