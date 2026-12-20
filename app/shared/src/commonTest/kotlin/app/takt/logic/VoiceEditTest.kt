package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.today
import app.takt.domain.contracts.EditKind
import app.takt.domain.contracts.EventSummary
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.contracts.InterpretResult
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** «Перенеси зарядку на 10», «сдвинь обед на час позже», «удали йогу» on the demo day (Friday 18.12.2026). */
class VoiceEditTest {
    private val day = Fixtures.demoDay()
    private fun id(title: String) = day.first { it.title == title }.id
    private fun parse(p: String): InterpretResult = CommandParser.parse(
        InterpretRequest(p, today = today, selectedDay = today, timeZone = "Europe/Berlin", defaultDurationMin = 30,
            existing = day.map { EventSummary(it.id, it.title, it.date, it.startMinute, it.durationMin, it.color) }),
    )
    private fun applied(p: String, title: String) = parse(p).let { r ->
        assertEquals(InterpretAction.Edit, r.action, p)
        assertEquals(listOf(id(title)), r.edit!!.candidateIds, p)
        EditApply.apply(day.first { it.id == id(title) }, r.edit!!)
    }

    @Test
    fun moveToATimeADayOrBoth() {
        assertEquals(17 * 60, applied("Перенеси зарядку на 17", "Зарядка")!!.startMinute)
        val tomorrow = applied("Перенеси обед с Лизой на завтра", "Обед с Лизой")!!
        assertEquals(Days.shift(today, 1), tomorrow.date)
        assertEquals(13 * 60, tomorrow.startMinute, "the time stays")
        val monday = applied("Перенеси йогу на понедельник в 7 вечера", "Йога")!!
        assertEquals(LocalDate(2026, 12, 21), monday.date)
        assertEquals(19 * 60, monday.startMinute)
    }

    @Test
    fun shiftRenameDoneDelete() {
        assertEquals(14 * 60, applied("Сдвинь обед на час позже", "Обед с Лизой")!!.startMinute)
        assertEquals(12 * 60 + 30, applied("Сдвинь обед на полчаса раньше", "Обед с Лизой")!!.startMinute)
        assertEquals("Стендап", applied("Переименуй планёрку в стендап", "Планёрка")!!.title)
        assertEquals(true, applied("Отметь зарядку сделанной", "Зарядка")!!.done)
        assertNull(applied("Удали йогу", "Йога"))
    }

    @Test
    fun ukrainianAndEnglish() {
        assertEquals(14 * 60, applied("Зсунь обід з Лізою на годину пізніше".replace("обід з Лізою", "обед"), "Обед с Лизой")!!.startMinute)
        assertNull(applied("Видали йогу", "Йога"))
        val english = CommandParser.parse(
            InterpretRequest("Move yoga to 5 pm", today = today, selectedDay = today, timeZone = "Europe/Berlin", defaultDurationMin = 30,
                existing = listOf(EventSummary("y", "Yoga", today, 18 * 60 + 30, 60, day.first().color))),
        )
        assertEquals(InterpretAction.Edit, english.action)
        assertEquals(listOf("y"), english.edit!!.candidateIds)
        assertEquals(17 * 60, english.edit!!.startMinute)
    }

    @Test
    fun aNameThatFitsNothingAsksAgain() {
        val r = parse("Удали бассейн")
        assertEquals(InterpretAction.None, r.action)
        val s = parse("Перенеси зарядку на потом")
        assertEquals(InterpretAction.None, s.action)
    }

    @Test
    fun crossingMidnightChangesTheDay() {
        val e = day.first { it.title == "Йога" }
        val late = EditApply.apply(e, app.takt.domain.contracts.EditChange(listOf(e.id), EditKind.Shift, shiftMin = 6 * 60))!!
        assertEquals(Days.shift(today, 1), late.date)
        assertEquals(30, late.startMinute)
    }
}
