package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class SleepTest {
    @Test fun silentBeforeTheNextSong() {
        for (flow in listOf(0L, 3000L, 12_000L)) assertTrue(100_000 + untilDoze(100_000, 261_000, flow) + DOZE_END <= 261_000 - flow)
        assertEquals(0, untilDoze(260_000, 261_000, 6000))
    }
    @Test fun aSongThatFlowsOverIsToldFromOneThatWasLeft() {
        assertTrue(flowedOver(clock = 255_000, end = 261_000, flow = 6000))
        assertTrue(flowedOver(clock = 261_200, end = 261_000, flow = 0))
        assertFalse(flowedOver(clock = 100_000, end = 261_000, flow = 12_000))
        assertFalse(flowedOver(clock = 100_000, end = Long.MAX_VALUE, flow = 0)) // it stood in a pause
    }
}
