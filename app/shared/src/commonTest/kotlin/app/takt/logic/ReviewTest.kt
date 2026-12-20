package app.takt.logic

import app.takt.Fixtures
import app.takt.domain.model.CalendarData
import app.takt.domain.model.DayPage
import app.takt.domain.model.Meeting
import app.takt.domain.model.MeetingPiece
import app.takt.domain.model.MeetingSummary
import app.takt.domain.time.Days
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReviewTest {
    private val today = Fixtures.today
    private val week = Days.weekStart(today)

    @Test
    fun theWeekGathersDecisionsOpenTasksAndTheBiggestThingsDone() {
        val plan = Fixtures.event("Планёрка", 600, 60, id = "p")
        val old = Fixtures.event("Старая встреча", 600, 60, date = Days.shift(week, -3), id = "o")
        val data = CalendarData(
            events = listOf(
                plan, old,
                Fixtures.event("Отчёт клиенту", 900, 120, done = true),
                Fixtures.event("Зарядка", 480, 15, done = true),
                Fixtures.event("Не сделано", 700, 300),
            ),
            meetings = listOf(
                Meeting(
                    "m", "p", seconds = 1800, pieces = listOf(MeetingPiece(0, "…")),
                    summary = MeetingSummary("", listOf("Релиз в марте", "Дизайн оставляем", "Третье"), listOf("Миша — макеты", "Лиза — отчёт")),
                    doneActions = listOf("Лиза — отчёт"),
                ),
                Meeting("x", "o", pieces = listOf(MeetingPiece(0, "…")), summary = MeetingSummary("", listOf("Прошлое"), listOf("Старое"))),
            ),
            pages = listOf(DayPage(today, text = "09:05 Код домофона"), DayPage(Days.shift(week, -1), text = "прошлое")),
        )
        val p = Review.build(data, week, Days.shift(week, 6))
        assertEquals(1, p.meetings)
        assertEquals(1800, p.meetingSeconds)
        assertEquals(listOf("Релиз в марте", "Дизайн оставляем"), p.decisions.map { it.text })
        assertEquals(listOf("Миша — макеты"), p.openTasks.map { it.text })
        assertEquals(listOf("Отчёт клиенту", "Зарядка"), p.done.map { it.title })
        assertEquals(1, p.notes)
        val text = Review.text(p, data)
        assertTrue("Релиз в марте" in text && "Код домофона" in text && "Прошлое" !in text)
        assertEquals("Хорошая неделя.", Review.decode("{\"text\":\"Хорошая неделя.\"}"))
    }

    @Test
    fun anEmptyWeekShowsNothing() {
        assertTrue(Review.build(CalendarData(), week, Days.shift(week, 6)).isEmpty)
    }
}
