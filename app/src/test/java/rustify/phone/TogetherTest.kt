package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class TogetherTest {
    private fun song(uri: String) = Track(uri, "x", emptyList(), Named("", ""), ms = 200_000)
    private val friend = Friend("f", "F", "", song("a"), true, 10_000, 100_000)
    private val now = 120_000L // they are at 30 s

    @Test fun `the same is heard`() {
        fun go(song: String, ms: Long, playing: Boolean, asked: Pair<String, Long>? = null) = step(friend, song, ms, playing, now, asked)
        assertEquals(Step.Start(30_000), go("b", 5000, true))
        assertEquals("it is asked for only once", Step.Fine, go("b", 5000, true, "a" to 90_500L))
        assertEquals(listOf(Step.Fine, Step.To(30_000)), listOf(go("a", 29_000, true), go("a", 33_000, true)))
        assertEquals(listOf(Step.Go(30_000), Step.Fine, Step.Start(30_000)), listOf(go("a", 12_000, false), go("a", 12_000, false, "a" to 90_000L), go("a", 199_000, false, "a" to 10_000L)))
        assertEquals("the next song is told soon", Step.Fine, step(friend, "a", 199_000, true, 288_000, null))
        val still = friend.copy(playing = false)
        assertEquals(listOf(Step.Wait, Step.Fine), listOf(step(still, "a", 9000, true, now, null), step(still, "a", 9000, false, now, null)))
        assertEquals("a file of their own", Step.Wait, step(friend.copy(track = song("")), "a", 9000, true, now, null))
    }
}
