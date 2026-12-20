package app.takt.logic

import app.takt.Fixtures.today
import app.takt.domain.contracts.EventSummary
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EnglishParserTest {
    // 18 December 2026 is a Friday.
    private val yoga = EventSummary("y1", "Yoga", today, 18 * 60 + 30, 60, EventColor.Gray)
    private fun parse(p: String) = CommandParser.parse(InterpretRequest(p, locale = "en-US", today = today, selectedDay = today, timeZone = "Europe/Berlin", defaultDurationMin = 30, existing = listOf(yoga)))

    @Test
    fun voiceScreenExamples() {
        assertEquals(listOf("Dentist", "Buy bread", "Call mum"), parse("Dentist tomorrow at 10, buy bread and call mum").drafts.map { it.title })
        assertEquals(listOf("Finish the report", "Gym"), parse("Finish the report today, gym in the evening").drafts.map { it.title })
        assertEquals("Yoga", parse("Yoga every Tuesday at 7 pm").drafts.single().title)
    }

    @Test
    fun timeDayAndTitle() {
        val d = parse("Tomorrow at 9 am workout").drafts.single()
        assertEquals("Workout", d.title)
        assertEquals(Days.shift(today, 1), d.date)
        assertEquals(9 * 60, d.startMinute)
        assertEquals(EventSymbol.Sport, d.symbol)
    }

    @Test
    fun colourDurationAndSeveralEvents() {
        val r = parse("Lunch at 13:00 for an hour, make it yellow and at 5 pm pick up the order")
        assertEquals(2, r.drafts.size)
        val (lunch, order) = r.drafts
        assertEquals("Lunch", lunch.title)
        assertEquals(13 * 60, lunch.startMinute)
        assertEquals(60, lunch.durationMin)
        assertEquals(EventColor.Yellow, lunch.color)
        assertEquals("Pick up the order", order.title)
        assertEquals(17 * 60, order.startMinute)
        assertEquals(EventSymbol.Bag, order.symbol)
    }

    @Test
    fun weekdaysDatesAndAfternoonHours() {
        val d = parse("Meeting with Liza on Monday at 3 for 90 minutes").drafts.single()
        assertEquals("Meeting with Liza", d.title)
        assertEquals(LocalDate(2026, 12, 21), d.date)
        assertEquals(15 * 60, d.startMinute)
        assertEquals(90, d.durationMin)
        val x = parse("Dentist on January 5 at 10:30 a.m.").drafts.single()
        assertEquals("Dentist", x.title)
        assertEquals(LocalDate(2027, 1, 5), x.date)
        assertEquals(10 * 60 + 30, x.startMinute)
        val evening = parse("Swimming on Monday evening").drafts.single()
        assertEquals("Swimming", evening.title)
        assertEquals(19 * 60, evening.startMinute)
        assertEquals(LocalDate(2026, 12, 21), evening.date)
    }

    @Test
    fun partsOfTheDayAndNoTime() {
        assertEquals(19 * 60, parse("Cinema tomorrow in the evening").drafts.single().startMinute)
        assertEquals(20 * 60 + 30, parse("Call mom at 8:30 pm").drafts.single().startMinute)
        val flex = parse("Buy flowers").drafts.single()
        assertNull(flex.startMinute)
        assertEquals("Buy flowers", flex.title)
        assertEquals("Walk in green park", parse("Walk in green park").drafts.single().title)
    }

    @Test
    fun recolourAnExistingEvent() {
        val r = parse("Make yoga pink")
        assertEquals(InterpretAction.Recolor, r.action)
        assertEquals(listOf("y1"), r.recolor!!.candidateIds)
        assertEquals(EventColor.Pink, r.recolor!!.color)
    }

    @Test
    fun russianStillGoesToTheRussianRules() {
        assertEquals("Зарядка", parse("Завтра в 9 утра зарядка").drafts.single().title)
    }
}
