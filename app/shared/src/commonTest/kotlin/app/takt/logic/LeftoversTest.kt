package app.takt.logic

import app.takt.Fixtures
import app.takt.domain.model.CalendarData
import app.takt.domain.model.Meeting
import app.takt.domain.time.Days
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LeftoversTest {
    private val today = Fixtures.today
    private val yesterday = Days.shift(today, -1)

    @Test
    fun onlyUndoneSingleEventsOfTheLastDaysComeBack() {
        val data = CalendarData(
            events = listOf(
                Fixtures.event("Позвонить в банк", null, 15, date = yesterday, id = "a"),
                Fixtures.event("Отчёт", 600, 60, date = Days.shift(today, -2), id = "b"),
                Fixtures.event("Сделано", 600, 60, date = yesterday, done = true),
                Fixtures.event("Давно", 600, 60, date = Days.shift(today, -10)),
                Fixtures.event("Сегодня", 600, 60, date = today),
                Fixtures.event("Зарядка", 480, 15, date = yesterday).copy(seriesId = "s"),
                Fixtures.event("Планёрка", 660, 30, date = yesterday, id = "m"),
            ),
            meetings = listOf(Meeting("mt", "m")),
        )
        assertEquals(listOf("b", "a"), Leftovers.find(data, today).map { it.id })
    }

    @Test
    fun aTimeStaysWhenStillAheadAndFreeOtherwiseTheTaskWaitsWithoutTime() {
        val report = Fixtures.event("Отчёт", 900, 60, date = yesterday, id = "r")
        val busy = Fixtures.event("Встреча", 930, 60, date = today)
        // 15:00 is ahead at 9:00 and free.
        assertEquals(900, Leftovers.carry(report, today, 540, emptyList()).startMinute)
        // Taken by a meeting today.
        assertNull(Leftovers.carry(report, today, 540, listOf(busy)).startMinute)
        // Already past.
        assertNull(Leftovers.carry(report, today, 960, emptyList()).startMinute)
        assertEquals(today, Leftovers.carry(report, today, 960, emptyList()).date)
    }
}
