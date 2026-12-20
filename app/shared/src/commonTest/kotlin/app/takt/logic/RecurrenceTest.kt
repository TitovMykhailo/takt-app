package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.today
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.model.CalendarData
import app.takt.domain.model.Repeat
import app.takt.domain.model.RepeatKind
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Repeating events (today is Friday 18.12.2026). */
class RecurrenceTest {
    private var n = 0
    private fun newId() = "r${++n}"
    private fun parse(p: String, selected: LocalDate = today) =
        CommandParser.parse(InterpretRequest(p, today = today, selectedDay = selected, timeZone = "Europe/Berlin", defaultDurationMin = 30))

    @Test
    fun russianPhrases() {
        fun check(p: String, kind: RepeatKind, days: List<Int>, date: LocalDate, title: String, start: Int? = null) {
            val r = parse(p)
            assertEquals(InterpretAction.Create, r.action, p)
            val d = r.drafts.single()
            assertEquals(Repeat(kind, days), d.repeat, p)
            assertEquals(date, d.date, p)
            assertEquals(title, d.title, p)
            if (start != null) assertEquals(start, d.startMinute, p)
        }
        check("Каждый вторник в 19 йога", RepeatKind.Weekly, listOf(2), LocalDate(2026, 12, 22), "Йога", 19 * 60)
        check("По будням в 9 зарядка", RepeatKind.Weekdays, emptyList(), today, "Зарядка", 9 * 60)
        check("Бассейн по вторникам и четвергам в 8", RepeatKind.Weekly, listOf(2, 4), LocalDate(2026, 12, 22), "Бассейн", 8 * 60)
        check("Каждый день в 22 чтение", RepeatKind.Daily, emptyList(), today, "Чтение", 22 * 60)
        check("По выходным пробежка утром", RepeatKind.Weekly, listOf(6, 7), LocalDate(2026, 12, 19), "Пробежка", 9 * 60)
        check("Каждый месяц 5 января оплатить интернет", RepeatKind.Monthly, emptyList(), LocalDate(2027, 1, 5), "Оплатить интернет")
        check("Каждую пятницу созвон с командой в 11", RepeatKind.Weekly, listOf(5), today, "Созвон с командой", 11 * 60)
        // Not a repeat: one Tuesday.
        assertNull(parse("Во вторник йога").drafts.single().repeat)
        assertNull(parse("Каждый вторник йога").let { Confidence.unsure("Каждый вторник йога", it) })
    }

    @Test
    fun ukrainianAndEnglish() {
        // «щопонеділка», «щовівторка»… are everyday Ukrainian: every Tuesday.
        assertEquals(Repeat(RepeatKind.Weekly, listOf(2)), parse("Щовівторка йога").drafts.single().repeat)
        assertEquals(Repeat(RepeatKind.Weekly, listOf(2)), parse("Кожного вівторка о 19 йога").drafts.single().repeat)
        assertEquals(Repeat(RepeatKind.Daily), parse("Щодня о 7 пробіжка").drafts.single().repeat)
        assertEquals(Repeat(RepeatKind.Weekly, listOf(1, 3)), parse("По понеділках і середах басейн").drafts.single().repeat)
        assertEquals(Repeat(RepeatKind.Weekly, listOf(2)), parse("Yoga every Tuesday at 7 pm").drafts.single().repeat)
        assertEquals(LocalDate(2026, 12, 22), parse("Yoga every Tuesday at 7 pm").drafts.single().date)
        assertEquals("Yoga", parse("Yoga every Tuesday at 7 pm").drafts.single().title)
        assertEquals(Repeat(RepeatKind.Weekdays), parse("Standup on weekdays at 10").drafts.single().repeat)
        assertEquals(Repeat(RepeatKind.Weekly, listOf(1, 4)), parse("Gym on Mondays and Thursdays").drafts.single().repeat)
        assertNull(parse("Gym on Monday").drafts.single().repeat)
        assertEquals(Repeat(RepeatKind.Monthly), parse("Rent monthly").drafts.single().repeat)
    }

    @Test
    fun seriesFillsAheadAndKeepsDeletions() {
        val first = Fixtures.event("Йога", 19 * 60, date = LocalDate(2026, 12, 22), id = "y")
        var data = Recurrence.start(CalendarData(), first, Repeat(RepeatKind.Weekly, listOf(2)), today, ::newId)
        val dates = data.events.map { it.date }.sorted()
        assertEquals(LocalDate(2026, 12, 22), dates.first())
        assertTrue(dates.all { it.dayOfWeek.ordinal == 1 })
        assertTrue(dates.last() <= Days.shift(today, Recurrence.HORIZON))
        assertEquals(9, dates.size) // Tuesdays 22.12 … 16.02
        assertTrue(data.events.all { it.seriesId == data.series.single().id })

        // A deleted occurrence does not come back; a week later the next Tuesday appears.
        val gone = data.events.first { it.date == LocalDate(2026, 12, 29) }
        data = data.copy(events = data.events - gone)
        data = Recurrence.fill(data, Days.shift(today, 7), ::newId)
        assertTrue(data.events.none { it.date == LocalDate(2026, 12, 29) })
        assertTrue(data.events.any { it.date == LocalDate(2027, 2, 23) })
        // Nothing to do: the same data.
        assertTrue(Recurrence.fill(data, Days.shift(today, 7), ::newId) === data)
    }

    @Test
    fun followingDeleteStopAndChange() {
        val first = Fixtures.event("Зарядка", 9 * 60, date = today, id = "z")
        val data = Recurrence.start(CalendarData(), first, Repeat(RepeatKind.Weekdays), today, ::newId)
        val monday = data.events.first { it.date == LocalDate(2026, 12, 21) }

        val cut = Recurrence.deleteFollowing(data, monday)
        assertEquals(listOf(today), cut.events.map { it.date })
        assertEquals(LocalDate(2026, 12, 20), cut.series.single().repeat.until)
        assertTrue(Recurrence.fill(cut, Days.shift(today, 30), ::newId).events.size == 1)

        val stopped = Recurrence.stopAfter(data, monday)
        assertEquals(listOf(today, monday.date), stopped.events.map { it.date }.sorted())

        val later = monday.copy(title = "Растяжка", startMinute = 8 * 60)
        val changed = Recurrence.applyFollowing(data, monday, later)
        assertEquals("Зарядка", changed.events.first { it.date == today }.title)
        assertTrue(changed.events.filter { it.date >= monday.date }.all { it.title == "Растяжка" && it.startMinute == 8 * 60 })
        // New occurrences copy the latest one.
        val filled = Recurrence.fill(changed, Days.shift(today, 14), ::newId)
        assertEquals("Растяжка", filled.events.maxBy { it.date }.title)
    }

    @Test
    fun monthlySkipsShortMonthsAndDescribe() {
        val first = Fixtures.event("Аренда", null, date = LocalDate(2026, 12, 31), id = "a")
        val data = Recurrence.start(CalendarData(), first, Repeat(RepeatKind.Monthly), LocalDate(2026, 12, 31), ::newId)
        assertEquals(listOf(LocalDate(2026, 12, 31), LocalDate(2027, 1, 31)), data.events.map { it.date }.sorted())
        assertEquals("Каждую неделю: Вт, Чт", Recurrence.describe(Repeat(RepeatKind.Weekly, listOf(4, 2)), today))
        assertEquals("Каждую неделю, пятница", Recurrence.describe(Repeat(RepeatKind.Weekly), today))
        assertEquals("По будням, до 1 января", Recurrence.describe(Repeat(RepeatKind.Weekdays, until = LocalDate(2027, 1, 1)), today))
    }
}
