package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class OpenedTest {
    private val song = Track("spotify:track:1a", "Song", listOf(Named("A", "spotify:artist:b"), Named("B", "spotify:artist:c")), Named("Al", "spotify:album:d"), "https://i.scdn.co/image/1")
    private fun one(n: Int) = Opened(Card("spotify:album:$n", "n$n"))
    @Test fun `the last ones are few, each once, the newest first`() {
        val all = (1..12).fold(emptyList<Opened>()) { all, n -> remembered(all, one(n)) }
        assertEquals((12 downTo 3).map { one(it) }, all)
        assertEquals(listOf(5, 12, 11).map { one(it) }, remembered(all, one(5)).take(3)); assertEquals(10, remembered(all, one(5)).size)
    }
    @Test fun `a song is kept whole`() {
        val kept = song.opened()
        assertEquals(Card("spotify:track:1a", "Song", "A, B", "https://i.scdn.co/image/1"), kept.card); assertEquals(song, kept.track)
        assertEquals(listOf(kept), json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Opened.serializer()), json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Opened.serializer()), listOf(kept))))
    }
    @Test fun `what is opened is known also when only a song names it`() {
        val artist = Card("spotify:artist:b", "Found", cover = "x", round = true)
        val found = Found("w", tracks = listOf(song), artists = listOf(artist))
        assertEquals(artist, found.card("spotify:artist:b"))
        assertEquals(Card("spotify:artist:c", "B", cover = song.cover, round = true), found.card("spotify:artist:c"))
        assertEquals(Card("spotify:album:d", "Al", cover = song.cover), found.card("spotify:album:d"))
        assertNull(found.card("spotify:album:e"))
    }
}
