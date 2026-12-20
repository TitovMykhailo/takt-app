package app.takt.logic

import app.takt.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NowTest {
    private val today = Fixtures.today
    private val events = listOf(
        Fixtures.event("Чтение", 540, 60),
        Fixtures.event("Звонок", 570, 15),
        Fixtures.event("Обед", 780, 60),
        Fixtures.event("Сделано", 600, 60, done = true),
    )

    @Test
    fun theOneEndingFirstIsNowAndTheNextComesWithinTwoHours() {
        assertEquals("Звонок", Now.current(events, today, 575)?.title)
        assertEquals("Чтение", Now.current(events, today, 590)?.title)
        assertNull(Now.current(events, today, 620))
        assertEquals("Обед", Now.next(events, today, 700)?.title)
        assertNull(Now.next(events, today, 620))
        assertEquals(40 * 60 - 30, Now.secondsLeft(events[0], 9 * 3600 + 20 * 60 + 30))
        assertEquals(0, Now.secondsLeft(events[0], 11 * 3600))
    }
}
