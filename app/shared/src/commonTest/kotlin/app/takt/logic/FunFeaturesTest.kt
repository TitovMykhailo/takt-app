package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.event
import app.takt.Fixtures.today
import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import app.takt.domain.time.Days
import app.takt.ui.theme.Backdrop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FunFeaturesTest {
    @Test
    fun backgroundPhrases() {
        assertEquals(Backdrop.Mint, Backdrop.fromPhrase("Поставь фон мята"))
        assertEquals(Backdrop.Dots, Backdrop.fromPhrase("фон в горошек"))
        assertEquals(Backdrop.Lavender, Backdrop.fromPhrase("Сделай фон фиолетовым"))
        assertEquals(Backdrop.Plain, Backdrop.fromPhrase("верни обычный фон"))
        // Not a background command: «фонарь» is not «фон», and an event phrase stays an event.
        assertNull(Backdrop.fromPhrase("Купить фонарь"))
        assertNull(Backdrop.fromPhrase("Завтра в 9 зарядка"))
    }

    @Test
    fun symbolsFromTitles() {
        assertEquals(EventSymbol.Sport, CommandParser.guessSymbol("Скалодром"))
        assertEquals(EventSymbol.Meal, CommandParser.guessSymbol("Обед с Лизой"))
        assertEquals(EventSymbol.Bag, CommandParser.guessSymbol("Забрать заказ"))
        assertEquals(EventSymbol.Screen, CommandParser.guessSymbol("Созвон с командой"))
        assertEquals(EventSymbol.Calendar, CommandParser.guessSymbol("Что-то ещё"))
    }

    @Test
    fun streakCountsDaysWithDoneEvents() {
        val events = listOf(
            event("a", 600, done = true, date = Days.shift(today, -1)),
            event("b", 600, done = true, date = Days.shift(today, -2)),
            event("c", 600, done = false, date = today),
            event("d", 600, done = true, date = Days.shift(today, -4)),
        )
        // Today has nothing done yet, so the streak still counts from yesterday.
        // A single day off (−3) does not break it: −1, −2 and −4 count.
        assertEquals(3, Stats.streak(events, today))
        assertEquals(4, Stats.streak(events + event("e", 700, done = true), today))
        assertEquals(0, Stats.streak(emptyList(), today))
    }

    @Test
    fun timeByColour() {
        val s = Stats.byColor(Fixtures.demoDay(), today, today)
        assertEquals(EventColor.Gray, s.first().first)
        assertEquals(Fixtures.demoDay().sumOf { it.durationMin }, s.sumOf { it.second })
    }
}
