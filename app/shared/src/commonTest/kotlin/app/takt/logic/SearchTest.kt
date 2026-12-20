package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.today
import app.takt.domain.model.CalendarData
import app.takt.domain.model.DayPage
import app.takt.domain.time.Days
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchTest {
    private val data = CalendarData(
        events = Fixtures.demoDay() + listOf(
            Fixtures.event("Обед с мамой", 13 * 60, date = Days.shift(today, -3), id = "past"),
            Fixtures.event("Обед", 12 * 60, date = Days.shift(today, 5), id = "soon").copy(note = "Взять ёлочные игрушки"),
        ),
        pages = listOf(DayPage(Days.shift(today, -1), text = "Долгий обед и прогулка по парку"), DayPage(today, text = "Ничего")),
    )

    @Test
    fun findsTitlesNotesAndPagesInAUsefulOrder() {
        val r = Search.run(data, "обед", today)
        // Today and ahead first, nearest on top; then the past.
        assertEquals(listOf("Обед с Лизой", "Обед", "Обед с мамой"), r.events.map { it.title })
        assertEquals(listOf(Days.shift(today, -1)), r.pages.map { it.date })
        assertEquals(listOf("soon"), Search.run(data, "елочные", today).events.map { it.id })
        assertEquals(listOf("Обед с мамой"), Search.run(data, "ОБЕД мамой", today).events.map { it.title })
        assertTrue(Search.run(data, "  ", today).isEmpty)
        assertTrue(Search.run(data, "кино", today).isEmpty)
    }

    @Test
    fun snippetAroundTheWord() {
        val s = Search.snippet("Утро было тихим. ".repeat(6) + "Потом обед в саду и долгий разговор. " + "Вечер. ".repeat(10), "обед", 20)
        assertTrue(s.startsWith("…") && s.endsWith("…") && "обед" in s, s)
    }

    @Test
    fun findsWhatWasSaidAtAMeeting() {
        val e = Fixtures.event("Планёрка", 10 * 60, id = "plan")
        val mt = app.takt.domain.model.Meeting(
            "m1", "plan", 600,
            pieces = listOf(
                app.takt.domain.model.MeetingPiece(5, "Всем привет, начинаем."),
                app.takt.domain.model.MeetingPiece(130, "Бюджет на рекламу оставляем прежним."),
                app.takt.domain.model.MeetingPiece(300, "Лиза подготовит отчёт до пятницы."),
            ),
            summary = app.takt.domain.model.MeetingSummary(takeaways = listOf("Запуск в марте")),
        )
        val d = data.copy(events = data.events + e, meetings = listOf(mt))
        val hit = Search.run(d, "бюджет рекламу", today).meetings.single()
        assertEquals(130, hit.at)
        assertEquals("Планёрка", hit.event?.title)
        // Found in the takeaways: no moment of the recording.
        assertEquals(null, Search.run(d, "марте", today).meetings.single().at)
        // Words from different places still find the meeting, the title counts too.
        assertEquals(1, Search.run(d, "планерка отчет", today).meetings.size)
        assertTrue(Search.run(d, "бюджет кино", today).meetings.isEmpty())
    }
}
