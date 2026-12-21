package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.today
import app.takt.domain.contracts.EventSummary
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.contracts.InterpretResult
import app.takt.domain.model.EventColor
import app.takt.domain.model.TaktEvent
import app.takt.domain.time.Days
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every phrase of prototype/source/unit.js plus the reference test of PROMPT_APP.md, section 6. */
class CommandParserTest {
    private val tomorrow = Days.shift(today, 1)
    private var existing: List<TaktEvent> = Fixtures.demoDay()

    private fun parse(phrase: String, selected: LocalDate = today, existing: List<TaktEvent> = this.existing): InterpretResult =
        CommandParser.parse(
            InterpretRequest(
                phrase = phrase, today = today, selectedDay = selected, timeZone = "Europe/Berlin", defaultDurationMin = 30,
                existing = existing.map { EventSummary(it.id, it.title, it.date, it.startMinute, it.durationMin, it.color) },
            ),
        )

    private fun drafts(phrase: String, selected: LocalDate = today) = parse(phrase, selected).drafts.map { Triple(it.title, it.date, it.startMinute) }

    @Test
    fun theVoiceScreenExamplesWork() {
        assertEquals(listOf("Дописать отчёт", "Спортзал"), drafts("Сегодня дописать отчёт, вечером спортзал").map { it.first })
        assertEquals(listOf("Йога"), drafts("Каждый вторник в 19 йога").map { it.first })
    }

    @Test
    fun aBrainDumpBecomesOneTaskPerThing() {
        assertEquals(
            listOf(Triple("Стоматолог", tomorrow, 600), Triple("Купить хлеб", tomorrow, null), Triple("Позвонить маме", tomorrow, null)),
            drafts("Завтра стоматолог в 10, купить хлеб и позвонить маме"),
        )
        // A list of things after a verb stays one task; «и» between things does not split.
        assertEquals(listOf("Купить хлеб, молоко и яйца", "Забрать посылку"), drafts("Купить хлеб, молоко и яйца, забрать посылку").map { it.first })
        assertEquals(listOf("Зарядка", "Обед с Лизой", "Спортзал"), drafts("Зарядка, обед с Лизой, спортзал").map { it.first })
        // A colour after a comma still belongs to its task.
        assertEquals(listOf("Скалодром"), drafts("Скалодром в 19:00, выдели синим").map { it.first })
    }

    @Test
    fun speechFillersAndAsidesAreDropped() {
        assertEquals(
            listOf(Triple("Купить хлеб", tomorrow, null), Triple("Позвонить маме", tomorrow, null), Triple("Стоматолог", tomorrow, 600)),
            drafts("Так, завтра надо где-то купить хлеб, потом позвонить маме, а ещё я забыл, у меня стоматолог в десять утра"),
        )
    }

    @Test
    fun referencePhrase() = runTest {
        // 18.12.2026, Europe/Berlin, default 30 minutes.
        val r = LocalCommandInterpreter().interpret(
            InterpretRequest(
                phrase = "Завтра в семь вечера скалодром на полтора часа, выдели синим. И в пять вечера забрать заказ",
                today = LocalDate(2026, 12, 18), selectedDay = LocalDate(2026, 12, 18), timeZone = "Europe/Berlin", defaultDurationMin = 30,
            ),
        )
        assertEquals(InterpretAction.Create, r.action)
        val (a, b) = r.drafts
        assertEquals("Скалодром", a.title)
        assertEquals(LocalDate(2026, 12, 19), a.date)
        assertEquals(19 * 60, a.startMinute)
        assertEquals(90, a.durationMin)
        assertEquals(EventColor.Sky, a.color)
        assertTrue(a.durationNamed)
        assertEquals("Забрать заказ", b.title)
        assertEquals(LocalDate(2026, 12, 19), b.date)
        assertEquals(17 * 60, b.startMinute)
        assertEquals(30, b.durationMin)
        assertEquals(EventColor.Gray, b.color)
        assertTrue(!b.durationNamed)
        assertEquals(2, r.drafts.size)
    }

    @Test
    fun samplePhraseOfTheVoiceScreen() {
        val (a, b) = parse("Завтра в 19:00 скалодром на 90 минут, выдели синим. И в 17:00 забрать заказ.").drafts
        assertEquals(listOf(1140, 90, EventColor.Sky), listOf(a.startMinute, a.durationMin, a.color))
        assertEquals(tomorrow, a.date)
        assertEquals("Скалодром", a.title)
        assertEquals(listOf(1020, EventColor.Gray, "Забрать заказ"), listOf(b.startMinute, b.color, b.title))
        assertEquals(a.date, b.date, "the day word applies to following fragments")
    }

    @Test
    fun spokenEveningTime() {
        val c = parse("Завтра в семь вечера скалодром на полтора часа, выдели синим").drafts.single()
        assertEquals(listOf<Any?>(1140, 90, "Скалодром"), listOf(c.startMinute, c.durationMin, c.title))
    }

    @Test
    fun recolorByName() {
        val r = parse("Покрась йогу в розовый")
        assertEquals(InterpretAction.Recolor, r.action)
        val yoga = existing.first { it.title == "Йога" }
        assertEquals(listOf(yoga.id), r.recolor!!.candidateIds)
        assertEquals(EventColor.Pink, r.recolor!!.color)
    }

    @Test
    fun clearColor() {
        val r = parse("Убери цвет у зарядки")
        assertEquals(EventColor.Gray, r.recolor!!.color)
        assertEquals(listOf(existing.first { it.title == "Зарядка" }.id), r.recolor!!.candidateIds)
    }

    @Test
    fun recolorUnknownAndAmbiguous() {
        val miss = parse("Покрась йогурт в розовый")
        assertEquals(InterpretAction.None, miss.action)
        assertTrue(miss.clarifications.single().startsWith("Не нашёл такое дело"))

        val morningYoga = Fixtures.event("Йога", 540)
        val both = existing + morningYoga
        val two = parse("Покрась йогу в розовый", existing = both)
        assertEquals(2, two.recolor!!.candidateIds.size, "several matches give a choice, never a random one")

        val timed = parse("Покрась йогу в 18:30 в розовый", existing = both)
        assertEquals(listOf(existing.first { it.title == "Йога" }.id), timed.recolor!!.candidateIds)
        assertEquals(EventColor.Pink, timed.recolor!!.color)

        assertEquals(InterpretAction.None, parse("Покрась йогу в 18:31 в розовый", existing = both).action)
        val noColor = parse("Покрась йогу")
        assertTrue(noColor.clarifications.single().startsWith("Назови цвет"))
    }

    @Test
    fun dayWordsAndSelectedDay() {
        assertEquals(listOf(Triple("Завтрак", today, 540)), drafts("Завтрак в 9"))
        val day = Days.shift(today, 4)
        assertEquals(listOf(Triple("Кофе", day, 540), Triple("Обед", tomorrow, 600)), drafts("В 9:00 кофе. Завтра в 10:00 обед", day))
        assertEquals(listOf(Triple("Кофе", today, 540), Triple("Обед", tomorrow, 600)), drafts("Сегодня в 9:00 кофе, завтра в 10:00 обед", day))
        assertEquals(listOf(Triple("Позавтракай завтра2", day, 480)), drafts("В 8 позавтракай завтра2", day), "only whole words are days")
        assertEquals(Days.shift(today, 2), parse("Послезавтра в 10 зал").drafts.single().date)
    }

    @Test
    fun onlyExplicitTimes() {
        for (at in listOf("в 19:00", "в 19", "19:00")) assertEquals(listOf(Triple("Купить два билета", today, 1140)), drafts("Купить два билета $at"))
        assertEquals(listOf(Triple("Купить 2 билета", today, null)), drafts("Купить 2 билета"))
        for ((word, h) in listOf("один" to 21, "два" to 22, "три" to 23)) assertEquals(listOf(Triple("Ужин", today, h * 60)), drafts("В двадцать $word ужин"))
    }

    @Test
    fun caseInsensitiveUnits() {
        val e = parse("Завтра в 7 ВЕЧЕРА йога на 2 ЧАСА").drafts.single()
        assertEquals(listOf<Any?>("Йога", tomorrow, 1140, 120), listOf(e.title, e.date, e.startMinute, e.durationMin))
    }

    @Test
    fun durations() {
        for ((phrase, n) in listOf("на 1,5 часа" to 90, "на 1.5 часа" to 90, "на 1 час 30 минут" to 90, "на час" to 60, "полчаса" to 30, "полтора часа" to 90)) {
            val x = parse("В 9 кофе $phrase").drafts.single()
            assertEquals(listOf<Any?>("Кофе", 540, n, true), listOf(x.title, x.startMinute, x.durationMin, x.durationNamed), phrase)
        }
    }

    @Test
    fun colourNeedsACommand() {
        val tea = parse("В 10:00 зелёный чай").drafts.single()
        assertEquals("Зелёный чай" to EventColor.Gray, tea.title to tea.color)
        for (suffix in listOf(", выдели синим", ", покрась в синий", ", пометь синим", ", сделай синим", ", отметь синим", " в синий цвет", " синим цветом", ", синий")) {
            val x = parse("В 10:00 зелёный чай$suffix").drafts.single()
            assertEquals("Зелёный чай" to EventColor.Sky, x.title to x.color, suffix)
        }
    }

    @Test
    fun missingFieldsStayDrafts() {
        val r = parse("Купить хлеб")
        val d = r.drafts.single()
        assertEquals(null, d.startMinute)
        assertEquals(30, d.durationMin)
        assertTrue(r.warnings.any { it.startsWith("Без времени") })
        assertEquals(InterpretAction.None, parse("   ").action)
        assertEquals("", parse("в 10").drafts.single().title, "an empty title is left for the review screen to ask")
    }

    @Test
    fun severalTasksWithJoiners() {
        val r = parse("В 9 зарядка, потом в 10 душ и в 11 работа")
        assertEquals(listOf("Зарядка", "Душ", "Работа"), r.drafts.map { it.title })
        assertEquals(listOf(540, 600, 660), r.drafts.map { it.startMinute })
    }

    // 18.12.2026 is a Friday.
    @Test
    fun weekdaysDatesAndDaysAhead() {
        assertEquals(listOf(Triple("Бассейн", LocalDate(2026, 12, 21), 19 * 60)), drafts("В понедельник вечером бассейн"))
        assertEquals(listOf(Triple("Кино", LocalDate(2026, 12, 25), 20 * 60)), drafts("В пятницу в 8 вечера кино"), "today's weekday means next week")
        assertEquals(listOf(Triple("Кино", LocalDate(2026, 12, 18), 20 * 60)), drafts("В эту пятницу в 8 вечера кино"), "«эту» on that weekday is today")
        assertEquals(listOf(Triple("Стоматолог", LocalDate(2027, 1, 5), 10 * 60 + 30)), drafts("5 января в 10:30 стоматолог"), "a passed date is next year")
        assertEquals(listOf(Triple("Отчёт", LocalDate(2026, 12, 21), null)), drafts("Через 3 дня отчёт"))
        assertEquals(listOf(Triple("Созвон", LocalDate(2026, 12, 25), 13 * 60)), drafts("Через неделю днём созвон"))
        assertEquals(listOf(Triple("Ужин", LocalDate(2026, 12, 20), 19 * 60)), drafts("Через пару дней в 7 вечером ужин"))
        assertEquals(listOf(Triple("Ёлка", LocalDate(2026, 12, 31), 18 * 60)), drafts("На 31-е декабря в 18 ёлка"))
    }

    @Test
    fun theDayCarriesToTheNextFragments() {
        val r = parse("Во вторник в 9 зарядка и в 13 обед")
        assertEquals(listOf(LocalDate(2026, 12, 22), LocalDate(2026, 12, 22)), r.drafts.map { it.date })
        assertEquals(listOf("Зарядка", "Обед"), r.drafts.map { it.title })
        val s = parse("В субботу в 10 рынок, в воскресенье в 12 бранч")
        assertEquals(listOf(LocalDate(2026, 12, 19), LocalDate(2026, 12, 20)), s.drafts.map { it.date })
        assertEquals(listOf("Рынок", "Бранч"), s.drafts.map { it.title })
    }

    @Test
    fun aTitleKeepsWordsThatOnlyLookLikeDays() {
        assertEquals(listOf(Triple("План дня", today, 9 * 60)), drafts("В 9 план дня"))
    }
}
