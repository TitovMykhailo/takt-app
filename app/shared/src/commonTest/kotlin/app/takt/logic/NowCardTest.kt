package app.takt.logic

import app.takt.domain.model.EventSymbol
import app.takt.domain.model.TaktEvent
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NowCardTest {
    private val day = LocalDate(2026, 12, 19)
    private val zone = TimeZone.UTC
    private fun ev(id: String, title: String, start: Int?, dur: Int = 60, done: Boolean = false, d: LocalDate = day) =
        TaktEvent(id = id, title = title, date = d, startMinute = start, durationMin = dur, timeZone = "UTC", done = done, symbol = EventSymbol.Sport)

    @Test
    fun theEventGoingOnNowWithTheNextOne() {
        val events = listOf(ev("a", "Зал", 10 * 60), ev("b", "Обед", 13 * 60), ev("c", "Отчёт", null), ev("d", "Вчера", 10 * 60, d = LocalDate(2026, 12, 18)))
        val card = NowCard.pick(events, day, 10 * 60 + 15, zone)!!
        assertEquals("a", card.eventId)
        assertEquals("figure.run", card.symbol)
        assertEquals(card.start + 3600, card.end)
        assertEquals("Дальше: Обед в 13:00", card.next)
    }

    @Test
    fun nothingBetweenEventsOrWhenDone() {
        val events = listOf(ev("a", "Зал", 10 * 60), ev("b", "Обед", 13 * 60, done = true))
        assertNull(NowCard.pick(events, day, 12 * 60, zone))
        assertNull(NowCard.pick(events, day, 13 * 60 + 10, zone))
        assertNull(NowCard.pick(events, day, 11 * 60, zone), "the end minute is already free")
    }

    @Test
    fun theOneEndingFirstWinsAnOverlap() {
        val events = listOf(ev("long", "Работа", 9 * 60, 480), ev("call", "Созвон", 10 * 60, 30))
        assertEquals("call", NowCard.pick(events, day, 10 * 60 + 5, zone)!!.eventId)
        assertEquals("long", NowCard.pick(events, day, 10 * 60 + 40, zone)!!.eventId)
    }
}
