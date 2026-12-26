package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class AwaitedTest {
    @Test fun `who asks while the list is on its way is not forgotten`() {
        val waiting = Awaited<String>(); val done = mutableListOf<String>()
        waiting.add("mix") { done += "first $it" }
        waiting.add("mix") { done += "second $it" } // ▶ or the end of the list, while the first is still loading
        waiting.add("other") { done += "other $it" }
        waiting.came("mix", "songs"); waiting.came("mix", "songs")
        assertEquals(listOf("first songs", "second songs"), done)
        waiting.failed("other"); waiting.came("other", "late")
        assertEquals("a list that failed starts nothing later", 2, done.size)
    }
}
