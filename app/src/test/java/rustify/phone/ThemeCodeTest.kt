package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class ThemeCodeTest {
    @Test fun `a theme goes into one line and comes back, as on the computer`() {
        val line = "rustify:theme:000000142b44ffffffadb5bdfff3c41522388fbcff1:Ночь"
        assertEquals(line, themeCode(THEMES[0], "Ночь"))
        val back = themeFromCode("вот моя тема: $line\nбери")!!
        assertEquals(THEMES[0].copy(key = "", ru = "Ночь", en = "Ночь"), back)
        assertNull(themeFromCode("rustify:theme:000000:x")); assertNull(themeFromCode("hello"))
        assertNull(themeFromCode(line.replace("8fbcff1:", "8fbcff2:")))
    }
}
