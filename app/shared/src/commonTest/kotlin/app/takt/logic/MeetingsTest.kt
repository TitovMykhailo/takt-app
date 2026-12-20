package app.takt.logic

import app.takt.domain.model.Meeting
import app.takt.domain.model.MeetingPiece
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeetingsTest {
    private val m = Meeting(
        "m", "e", seconds = 1500,
        pieces = listOf(
            MeetingPiece(0, "Всем привет, начинаем планёрку по запуску. Сегодня обсуждаем сроки и дизайн."),
            MeetingPiece(50, "Договорились, что релиз будет в марте. Дизайн экранов оставляем как есть."),
            MeetingPiece(100, "Мише нужно подготовить макеты до пятницы. Лиза отправит отчёт клиенту завтра."),
            MeetingPiece(650, "Ещё немного про бюджет на рекламу и каналы продвижения в соцсетях."),
            MeetingPiece(700, "Ну и всё, спасибо."),
        ),
        marks = listOf(660),
    )

    @Test
    fun rulesFindDecisionsTasksAndMarkedMoments() {
        val s = Meetings.rules(m)
        assertTrue(s.takeaways.any { "релиз будет в марте" in it }, s.toString())
        assertTrue(s.takeaways.any { "бюджет на рекламу" in it }, "a marked moment counts: $s")
        assertEquals(listOf("Мише нужно подготовить макеты до пятницы.", "Лиза отправит отчёт клиенту завтра."), s.actions)
        assertEquals("", s.summary)
        assertEquals("", s.source)
    }

    @Test
    fun greetingsAndThanksAreNeverTakeaways() {
        val s = Meetings.rules(m.copy(marks = listOf(5)))
        assertTrue(s.takeaways.none { "Всем привет" in it || "спасибо" in it }, s.toString())
        assertTrue(s.takeaways.any { "оставляем как есть" in it }, "«оставляем» is a decision: $s")
        // A mark gives one sentence, the closest before it.
        assertEquals(1, s.takeaways.count { "обсуждаем сроки" in it }, s.toString())
    }

    @Test
    fun ukrainianAndEnglishMarkers() {
        val uk = Meeting("u", "e", pieces = listOf(MeetingPiece(0, "Домовилися перенести зустріч на вівторок. Треба зробити презентацію до п'ятниці.")))
        val s = Meetings.rules(uk)
        assertEquals(listOf("Домовилися перенести зустріч на вівторок."), s.takeaways)
        assertEquals(listOf("Треба зробити презентацію до п'ятниці."), s.actions)
        val en = Meetings.rules(Meeting("x", "e", pieces = listOf(MeetingPiece(0, "We agreed to ship in May. Anna will send the draft by Friday."))))
        assertEquals(listOf("We agreed to ship in May."), en.takeaways)
        assertEquals(listOf("Anna will send the draft by Friday."), en.actions)
    }

    @Test
    fun withoutMarkersAFewSentencesAndChunks() {
        val plain = Meeting("p", "e", pieces = (0 until 9).map { MeetingPiece(it * 60, "Говорим о разном номер $it и ещё немного слов") })
        assertEquals(3, Meetings.rules(plain).takeaways.size)
        assertEquals(listOf(10, 3), Meetings.chunks((0 until 13).map { MeetingPiece(it * 60, "x") }).map { it.size })
        assertEquals("В записи нет разборчивой речи.", Meetings.rules(Meeting("z", "e")).summary)
    }

    @Test
    fun modelAnswerIsChecked() {
        val ok = Meetings.decode("""Вот: {"summary":"Обсудили запуск.","takeaways":["Релиз в марте"," ","Релиз в марте"],"actions":["Миша — макеты — пятница"]}""", "Groq")!!
        assertEquals(listOf("Релиз в марте"), ok.takeaways)
        assertEquals("Groq", ok.source)
        assertNull(Meetings.decode("""{"summary":"","takeaways":[]}""", "Groq"))
        assertNull(Meetings.decode("not json", "Groq"))
        assertTrue(Meetings.partText(m.pieces, m.marks).contains("[10:50 ★] Ещё немного"), Meetings.partText(m.pieces, m.marks))
    }

    @Test
    fun markdownHasEverything() {
        val md = Meetings.markdown(m.copy(summary = Meetings.rules(m), handNotes = "Схема на доске"), null)
        assertTrue("## Главное" in md && "## Задачи" in md && "- [ ] Мише нужно" in md && "Схема на доске" in md && "[0:50] Договорились" in md, md)
    }

    @Test
    fun answersAQuestionFromTheRightSentences() {
        val mt = Meeting(
            "q", "e", 900,
            pieces = listOf(
                MeetingPiece(10, "Всем привет, начинаем планёрку."),
                MeetingPiece(120, "По бюджету решили оставить сорок тысяч на квартал."),
                MeetingPiece(400, "Сайт запускаем в марте, дизайн почти готов."),
                MeetingPiece(700, "Бюджета на рекламу в соцсетях пока не будет."),
            ),
        )
        assertEquals(listOf(120, 700), Meetings.find(mt, "Что решили про бюджет?").map { it.at })
        assertEquals(listOf(400), Meetings.find(mt, "когда запуск сайта").map { it.at })
        assertTrue(Meetings.find(mt, "что было").isEmpty())
        assertEquals(listOf(400), Meetings.find(mt, "Что с дизайном?").map { it.at })
        assertEquals("Оставили сорок тысяч.", Meetings.decodeAnswer("""Ответ: {"answer":"Оставили сорок тысяч."}"""))
        assertEquals(null, Meetings.decodeAnswer("не знаю"))
    }
}
