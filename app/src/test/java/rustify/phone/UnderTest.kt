package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class UnderTest {
    @Test fun `only foreign letters are read, and Japanese signs not as Chinese`() {
        val ways = mutableListOf<String>()
        val read = { way: String, text: String -> ways += way; "x $text" }
        assertEquals(listOf("", "x 사랑해", "", ""), readings(listOf("Hello, señor", "사랑해", "привет", ""), true, read))
        assertEquals("x привет", readings(listOf("привет"), false, read)[0])
        ways.clear(); readings(listOf("しずむ", "学校"), true, read)
        assertEquals(List(2) { "Katakana-Latin; Hiragana-Latin" }, ways)
    }
    @Test fun `questions are short and not asked twice`() {
        val song = (0 until 40).map { "line number ${it % 30} of the song" }
        val parts = parts(song, true)
        assertEquals(30, parts.sumOf { it.size }); assertTrue(parts.all { it.joinToString("\n").length <= 480 })
        assertTrue(parts(listOf("Привет, мир", "♪", ""), true).isEmpty())
    }
    @Test fun `what the service says stands under its line`() {
        val lines = listOf("One", "Two", "One")
        val meant = meanings(lines, true) { words, to -> assertEquals("One\nTwo" to "ru", words to to); 200 to """{"responseData":{"translatedText":"Раз\nДва","detectedLanguage":"en"},"responseStatus":200}""" }
        assertEquals(listOf("Раз", "Два", "Раз"), meant)
        assertEquals(mapOf("One" to "uan\nРаз", "Two" to "Два"), under(lines, listOf("uan", "", "uan"), meant))
        assertEquals(true, assertThrows(Refusal::class.java) { meanings(lines, true) { _, _ -> 429 to "" } }.limit)
        assertEquals(listOf("", "", ""), meanings(lines, true) { _, _ -> 403 to """{"responseStatus":"403"}""" })
    }
}
