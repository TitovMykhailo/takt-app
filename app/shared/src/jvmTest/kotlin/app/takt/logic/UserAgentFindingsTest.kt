package app.takt.logic

import app.takt.Fixtures.today
import app.takt.data.CalendarCodec
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.model.EventSymbol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the simulated users (scratch Playwright personas) found by hand, kept so it does not come back. */
class UserAgentFindingsTest {
    private fun one(p: String) = CommandParser.parse(
        InterpretRequest(p, locale = "ru-RU", today = today, selectedDay = today, timeZone = "Europe/Kyiv", defaultDurationMin = 30, nowMinute = 600),
    ).drafts.single()

    @Test fun dayOfMonthIsADeadline() {
        val d = one("до 25 числа сдать отчёт")
        assertEquals("Сдать отчёт", d.title)
        assertEquals(25, d.deadline!!.day)
        assertTrue(d.deadline!! >= today)
    }

    @Test fun passedDayOfMonthMeansNextMonth() {
        val d = one("до ${today.day - 1 + if (today.day == 1) 2 else 0} числа оплатить квартиру")
        assertTrue(d.deadline!! >= today, "a passed day is next month's")
    }

    @Test fun optionalWordSetsTheFlag() {
        val d = one("сверка с банком необязательно")
        assertEquals("Сверка с банком", d.title)
        assertTrue(d.optional)
        assertTrue(one("необов'язково прибрати").optional)
    }

    @Test fun callsGetAPhoneNotAScreen() {
        assertEquals(EventSymbol.Phone, CommandParser.guessSymbol("Позвонить внучке Маше"))
        assertEquals(EventSymbol.Screen, CommandParser.guessSymbol("Созвон с командой"))
        assertEquals(EventSymbol.Phone, EnglishParser.guessSymbol("Call mom"))
    }

    @Test fun unknownPictogramFromANewerVersionDoesNotBreakTheFile() {
        val data = app.takt.domain.model.CalendarData(events = listOf(app.takt.Fixtures.event("Звонок", 600, symbol = EventSymbol.Phone)))
        val text = CalendarCodec.encode(data).replace("\"phone\"", "\"rocket\"")
        assertTrue("rocket" in text)
        val back = CalendarCodec.decode(text) { "x" }.data.events.single()
        assertEquals(EventSymbol.Calendar, back.symbol)
    }
}
