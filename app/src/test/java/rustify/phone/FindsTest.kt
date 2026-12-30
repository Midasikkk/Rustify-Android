package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class FindsTest {
    private fun t(uri: String) = Track(uri, uri, listOf(Named("A")), ms = 100_000)

    @Test fun `a song pleases when it is heard to the end or once more`() {
        assertEquals(listOf(true, true, false, false), listOf(likedIt(100_000, 95_000, 1), likedIt(100_000, 60_000, 2), likedIt(100_000, 60_000, 1), likedIt(100_000, 20_000, 9)))
        assertFalse(likedIt(0, 60_000, 2))
    }

    @Test fun `the finds keep the newest first and forget what the user has`() {
        var finds = Finds()
        for (uri in listOf("a", "b", "a")) finds = finds.with(t(uri), "2026")
        assertEquals(listOf("b", "a"), finds.tracks.map { it.uri })
        finds = finds.without("b").with(t("b"), "2026")
        assertEquals("what was taken out does not come back", listOf("a"), finds.tracks.map { it.uri })
        assertTrue(finds.sifted(setOf("a")).tracks.isEmpty())
        assertEquals(finds, finds.with(t("e").copy(uri = "spotify:episode:e"), "2026").with(t("f").copy(local = true), "2026"))
        for (n in 0 until 250) finds = finds.with(t("n$n"), "2026")
        assertEquals(listOf(200, "n249"), listOf(finds.tracks.size, finds.tracks[0].uri))
    }
}
