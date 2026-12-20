package app.takt.logic

import app.takt.Fixtures
import app.takt.domain.time.Days
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AskTest {
    private val today = Fixtures.today

    @Test
    fun questionsInThreeLanguagesNameTheirDay() {
        assertEquals(Ask.Question(Ask.Kind.Free, Days.shift(today, 1)), Ask.parse("Когда я свободен завтра?", today))
        assertEquals(Ask.Kind.Free, Ask.parse("есть ли окно в пятницу", today)?.kind)
        assertEquals(Ask.Question(Ask.Kind.Agenda, today), Ask.parse("Что у меня сегодня?", today))
        assertEquals(Ask.Question(Ask.Kind.Agenda, Days.shift(today, 2)), Ask.parse("що в мене післязавтра", today))
        assertEquals(Ask.Kind.Free, Ask.parse("Коли я вільний?", today)?.kind)
        assertEquals(Ask.Question(Ask.Kind.Free, Days.shift(today, 1)), Ask.parse("When am I free tomorrow?", today))
        assertEquals(Ask.Kind.Agenda, Ask.parse("What do I have on Friday?", today)?.kind)
    }

    @Test
    fun plansAreNotQuestions() {
        assertNull(Ask.parse("Завтра в 9 зарядка", today))
        assertNull(Ask.parse("Свободное время с детьми в 18:00", today))
        assertEquals(Ask.Kind.Free, Ask.parse("Покажи свободное время в среду", today)?.kind)
    }

    @Test
    fun aWeekdayMeansTheNextOneAndTodaysNameMeansToday() {
        val name = listOf("понедельник", "вторник", "среду", "четверг", "пятницу", "субботу", "воскресенье")[today.dayOfWeek.ordinal]
        assertEquals(today, Ask.dateIn("что у меня в $name", today))
        assertEquals(Days.shift(today, 7), Ask.dateIn("что у меня в следующий $name", today))
    }

    @Test
    fun freeWindowsGoAroundTimedEventsAndStartFromNow() {
        val events = listOf(
            Fixtures.event("Чтение", 540, 60),
            Fixtures.event("Обед", 780, 60),
            Fixtures.event("Без времени", null, 30),
            Fixtures.event("Завтра", 600, 600, date = Days.shift(today, 1)),
        )
        assertEquals(
            listOf(Ask.Window(480, 540), Ask.Window(600, 780), Ask.Window(840, 1320)),
            Ask.free(events, today, null),
        )
        // At 10:07 the first window starts at 10:15.
        assertEquals(Ask.Window(615, 780), Ask.free(events, today, 607).first())
        // A window shorter than half an hour is not offered.
        assertEquals(listOf(Ask.Window(480, 540)), Ask.free(events + Fixtures.event("Плотно", 615, 1000), today, null))
    }
}
