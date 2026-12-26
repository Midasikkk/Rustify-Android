package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class EndTest {
    private fun song(uri: String) = Track(uri, uri, emptyList(), Named("", ""), ms = 100_000)
    private val nearEnd = Now(song("last"), true, 97_000, 0)

    @Test fun `only Spotify leaving the song is the end of a list, not a pause from outside`() {
        fun heard(uri: String, ms: Long, playing: Boolean = false) = ranOut(nearEnd, Now(song(uri), playing, ms, 0), 0)
        assertFalse("headset, call, the Spotify app", heard("last", 97_000))
        assertFalse("a pause at the very end", heard("last", 100_000))
        assertTrue("it has gone back to the first song", heard("first", 0))
        assertTrue("it has gone back to the beginning", heard("last", 0))
        assertFalse(heard("first", 0, playing = true))
        assertFalse(ranOut(nearEnd, Now(), 0))
        assertFalse("far from the end", ranOut(nearEnd.copy(ms = 40_000), Now(song("first"), false), 0))
    }
    @Test fun `the theme Violet is the one of the computer`() {
        val ini = "sky_top = 000000\nsky_bottom = 36175c\nstars = on\ntext = ffffff\nsubtext = b8b2c4\nbutton = d3bcff\ncard = 0c0218\nrow = b48cf0 ; a remark"
        val violet = THEMES.first { it.key == "violet" }
        assertEquals(themeOf(ini, "x")!!.copy(key = "violet", ru = violet.ru, en = violet.en), violet)
    }
}
