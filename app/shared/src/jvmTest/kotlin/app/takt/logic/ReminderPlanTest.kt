package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.event
import app.takt.Fixtures.today
import app.takt.domain.model.UserSettings
import app.takt.domain.time.Days
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReminderPlanTest {
    private val clock = Fixtures.clock(8, 30)
    private val zone: TimeZone = clock.timeZone()

    @Test
    fun remindsBeforeFutureEventsAndPlansMornings() {
        val events = listOf(
            event("Утро", 8 * 60), // already started: no reminder
            event("Йога", 9 * 60),
            event("Готово", 10 * 60, done = true),
            event("Завтра", 7 * 60, date = Days.shift(today, 1)),
            event("Далеко", 9 * 60, date = Days.shift(today, 10)),
        )
        val plan = ReminderPlan.build(events, UserSettings(eveningDigest = false), clock.now(), zone)
        val ids = plan.map { it.id }
        assertTrue(ids.any { it.startsWith("event-") && plan.first { p -> p.id == it }.title == "Йога" })
        assertEquals(listOf("Йога", "План на день", "Завтра"), plan.map { it.title })
        assertEquals("Через 10 мин, в 09:00", plan.first().body)
        assertEquals("1 событие · первое в 07:00: Завтра", plan[1].body)
        // Sorted in time; the morning plan of today (08:00) has already passed.
        assertEquals(plan.sortedBy { it.atEpochSec }, plan)
    }

    @Test
    fun offWhenSwitchedOff() {
        val events = listOf(event("Йога", 12 * 60))
        assertTrue(ReminderPlan.build(events, UserSettings(remindBefore = 0, morningDigest = false, eveningDigest = false), clock.now(), zone).isEmpty())
    }

    @Test
    fun neverMoreThanTheSystemKeeps() {
        val many = (0 until 200).map { event("Дело $it", 10 * 60 + it % 600, date = Days.shift(today, it % 7)) }
        assertEquals(ReminderPlan.LIMIT, ReminderPlan.build(many, UserSettings(), clock.now(), zone).size)
    }

    @Test
    fun eveningAsksHowTheDayWentUnlessThePageIsWritten() {
        val events = listOf(
            event("Йога", 9 * 60),
            event("Кино", 21 * 60, 120, date = Days.shift(today, 1)),
            event("Бег", 9 * 60, date = Days.shift(today, 2)),
        )
        val pages = listOf(app.takt.domain.model.DayPage(Days.shift(today, 2), mood = 4))
        val plan = ReminderPlan.build(events, UserSettings(remindBefore = 0, morningDigest = false), clock.now(), zone, pages)
        assertEquals(listOf("page:$today", "page:${Days.shift(today, 1)}"), plan.map { it.target })
        assertEquals("Как прошёл день?", plan.first().title)
        // After the late film (21:00–23:00), not in the middle of it.
        val tomorrow = plan[1]
        val filmEnd = kotlinx.datetime.LocalDateTime(Days.shift(today, 1), kotlinx.datetime.LocalTime(23, 15))
        assertEquals(filmEnd.toInstant(zone).epochSeconds, tomorrow.atEpochSec)
    }

    @Test
    fun remindersKnowWhatToOpen() {
        val plan = ReminderPlan.build(listOf(event("Йога", 12 * 60)), UserSettings(eveningDigest = false), clock.now(), zone)
        assertTrue(plan.first { it.id.startsWith("event-") }.target.startsWith("event:"))
    }
}
