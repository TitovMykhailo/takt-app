package app.takt.logic

import app.takt.Fixtures.today
import app.takt.domain.contracts.EventSummary
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.model.EventColor
import app.takt.domain.time.Days
import app.takt.ui.theme.Backdrop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UkrainianParserTest {
    private val yoga = EventSummary("y1", "Йога", today, 18 * 60 + 30, 60, EventColor.Gray)
    private fun parse(p: String) = CommandParser.parse(InterpretRequest(p, locale = "uk-UA", today = today, selectedDay = today, timeZone = "Europe/Kyiv", defaultDurationMin = 30, existing = listOf(yoga)))

    @Test
    fun voiceScreenExamples() {
        assertEquals(listOf("Стоматолог", "Купити хліб", "Подзвонити мамі"), parse("Завтра стоматолог о 10, купити хліб і подзвонити мамі").drafts.map { it.title })
        assertEquals(listOf("Дописати звіт", "Спортзал"), parse("Сьогодні дописати звіт, увечері спортзал").drafts.map { it.title })
        val yoga = parse("Щовівторка о 19 йога").drafts.single()
        assertEquals("Йога", yoga.title)
        assertEquals(19 * 60, yoga.startMinute)
    }

    @Test
    fun dayTimeAndTitleStayUkrainian() {
        val d = parse("Завтра о 9 ранку зарядка").drafts.single()
        assertEquals("Зарядка", d.title)
        assertEquals(Days.shift(today, 1), d.date)
        assertEquals(9 * 60, d.startMinute)
    }

    @Test
    fun theReferencePhraseInUkrainian() {
        val r = parse("Завтра о 19:00 скеледром на 90 хвилин, виділи синім. І о 17:00 забрати замовлення")
        assertEquals(2, r.drafts.size)
        val (climb, order) = r.drafts
        assertEquals("Скеледром", climb.title)
        assertEquals(19 * 60, climb.startMinute)
        assertEquals(90, climb.durationMin)
        assertEquals(EventColor.Sky, climb.color)
        assertEquals("Забрати замовлення", order.title)
        assertEquals(17 * 60, order.startMinute)
        assertEquals(Days.shift(today, 1), order.date)
    }

    @Test
    fun spokenHoursAndDurations() {
        val d = parse("Сьогодні о сьомій вечора кіно на півтори години").drafts.single()
        assertEquals("Кіно", d.title)
        assertEquals(today, d.date)
        assertEquals(19 * 60, d.startMinute)
        assertEquals(90, d.durationMin)
        val e = parse("Післязавтра об одинадцятій зустріч з Олею на годину").drafts.single()
        assertEquals("Зустріч з Олею", e.title)
        assertEquals(Days.shift(today, 2), e.date)
        assertEquals(11 * 60, e.startMinute)
        assertEquals(60, e.durationMin)
    }

    @Test
    fun recolourAndBackgrounds() {
        val r = parse("Пофарбуй йогу в рожевий")
        assertEquals(InterpretAction.Recolor, r.action)
        assertEquals(listOf("y1"), r.recolor!!.candidateIds)
        assertEquals(EventColor.Pink, r.recolor!!.color)
        assertEquals(Backdrop.Lavender, Backdrop.fromPhrase("Постав тло лаванда"))
        assertEquals(Backdrop.Mint, Backdrop.fromPhrase("постав тло м’ята"))
        assertEquals(Backdrop.Grid, Backdrop.fromPhrase("тло зошит"))
        assertTrue(Ukrainian.looksUkrainian("Сьогодні кіно") && !Ukrainian.looksUkrainian("Сегодня кино"))
    }
}

class UkrainianDaysTest {
    private fun parse(p: String) = CommandParser.parse(InterpretRequest(p, locale = "uk-UA", today = today, selectedDay = today, timeZone = "Europe/Kyiv", defaultDurationMin = 30))

    @Test
    fun weekdaysAndDatesInUkrainian() {
        val a = parse("У понеділок увечері басейн").drafts.single()
        assertEquals(kotlinx.datetime.LocalDate(2026, 12, 21), a.date)
        assertEquals(19 * 60, a.startMinute)
        assertEquals("Басейн", a.title)
        val b = parse("5 січня о 10:30 стоматолог").drafts.single()
        assertEquals(kotlinx.datetime.LocalDate(2027, 1, 5), b.date)
        assertEquals("Стоматолог", b.title)
        val c = parse("Через тиждень у четвер нічого, а через 3 дні звіт").drafts.last()
        assertEquals(Days.shift(today, 3), c.date)
    }
}

class UkrainianDetectionTest {
    @Test
    fun russianPhrasesStayRussian() {
        listOf("Позвонить маме об этом", "Завтра в 9 утра зарядка", "Через год отпуск").forEach {
            kotlin.test.assertFalse(Ukrainian.looksUkrainian(it), it)
        }
    }
}
