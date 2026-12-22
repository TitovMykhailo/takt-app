package app.takt.logic

import app.takt.domain.contracts.EditKind
import app.takt.domain.contracts.EventSummary
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.model.EventColor
import app.takt.domain.model.RepeatKind
import app.takt.domain.contracts.PlanRequest
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Phrases simulated users (iteration 4, new agents) said that were misread; each was reproduced before the fix. */
class AgentRound4Test {
    private val friday = LocalDate(2026, 12, 18)
    private val meeting = EventSummary("m1", "Встреча с заказчиком", LocalDate(2026, 12, 19), 11 * 60, 60, EventColor.Gray)

    private fun parse(p: String, existing: List<EventSummary> = emptyList()) =
        CommandParser.parse(InterpretRequest(p, today = friday, selectedDay = friday, timeZone = "Europe/Kyiv", defaultDurationMin = 30, existing = existing, nowMinute = 420))

    @Test fun theVerbInTheMiddleStillMoves() {
        // Taras: «встречу с заказчиком перенеси на два часа дня» made a new task «Встречу с заказчиком перенеси дня».
        for (p in listOf("встречу с заказчиком перенеси на два часа дня", "надо перенести встречу с заказчиком на 14", "перенеси встречу с заказчиком на 14")) {
            val r = parse(p, listOf(meeting))
            assertEquals(InterpretAction.Edit, r.action, p)
            assertEquals(EditKind.Move, r.edit!!.kind, p)
            assertEquals(14 * 60, r.edit!!.startMinute, p)
        }
    }

    @Test fun withoutSuchAnEventItIsNotADeletion() {
        // The turned order is used only when it names an existing event.
        val r = parse("купить продукты и убрать квартиру")
        assertEquals(listOf("Купить продукты", "Убрать квартиру"), r.drafts.map { it.title })
    }

    @Test fun everyMorningIsARepeat() {
        // Vika: «зарядка каждое утро в 7 кроме выходных» became one task today with the whole phrase as its title.
        for (p in listOf("зарядка каждое утро в 7 кроме выходных", "каждое утро в 7 зарядка кроме выходных")) {
            val d = parse(p).drafts.single()
            assertEquals("Зарядка", d.title, p)
            assertEquals(RepeatKind.Weekdays, d.repeat!!.kind, p)
            assertEquals(7 * 60, d.startMinute, p)
        }
        for (p in listOf("щоранку о 7 зарядка", "кожного ранку о 7 зарядка", "каждый вечер в 21 таблетки")) {
            val d = parse(p).drafts.single()
            assertEquals(RepeatKind.Daily, d.repeat!!.kind, p)
        }
    }

    @Test fun theTenthOfEveryMonth() {
        // Vika: «10 числа каждого месяца» became the 22nd (today's date) with «10 числа» in the title.
        val d = parse("оплатить коммуналку 10 числа каждого месяца").drafts.single()
        assertEquals("Оплатить коммуналку", d.title)
        assertEquals(RepeatKind.Monthly, d.repeat!!.kind)
        assertEquals(LocalDate(2027, 1, 10), d.date)
    }

    @Test fun oneOClockAndFromEight() {
        // Oleg: «обед с дистрибьютором в час» → «Обед с дистрибьютором в» at a proposed time.
        val lunch = parse("обед с дистрибьютором в час").drafts.single()
        assertEquals("Обед с дистрибьютором", lunch.title)
        assertEquals(13 * 60, lunch.startMinute)
        // Taras: «з восьми на Позняках объект» → the hour in the title.
        val site = parse("завтра з восьми на Позняках объект").drafts.single()
        assertEquals(8 * 60, site.startMinute)
        assertTrue(!site.title.contains("восьми"))
        assertEquals(8 * 60, parse("завтра с восьми объект").drafts.single().startMinute)
        // Ranges are untouched.
        assertEquals(120, parse("с 8 до 10 совещание").drafts.single().durationMin)
    }

    @Test fun anInstructionIsNotATask() {
        // Oleg: «найди где свободно» became a task «Найди где свободно».
        val r = parse("в 15 встреча с юристом, найди где свободно")
        assertEquals(listOf("Встреча с юристом"), r.drafts.map { it.title })
        assertNull(r.drafts.firstOrNull { it.title.startsWith("Найди") })
    }

    @Test fun rightAfterAnEarlyEvent() {
        // Max: gym 7:00–8:00, «then call the landlord» → «Right after the one before» at 9:00, an hour later.
        val gym = TaktEvent("g", "Gym", friday, 7 * 60, 60, "Europe/Kyiv")
        val call = TaktEvent("c", "Call the landlord", friday, null, 15, "Europe/Kyiv")
        val p = LocalDayPlanner().propose(PlanRequest(friday, listOf(gym), listOf(call), 9 * 60, 21 * 60, 10, false, nowMinute = 6 * 60, spread = true, follows = mapOf("c" to "g")))
        assertEquals(8 * 60 + 10, p.placed.single().startMinute)
        // Not before now: at 8:30 it goes at 8:30.
        val late = LocalDayPlanner().propose(PlanRequest(friday, listOf(gym), listOf(call), 9 * 60, 21 * 60, 10, false, nowMinute = 8 * 60 + 30, spread = true, follows = mapOf("c" to "g")))
        assertEquals(8 * 60 + 30, late.placed.single().startMinute)
    }

    @Test fun typedTimes() {
        // Taras could not type the start time; what people type is read.
        for ((t, want) in listOf("8:00" to 480, "8.00" to 480, "8-00" to 480, "8 00" to 480, "800" to 480, "0800" to 480, "8" to 480, "1730" to 1050)) assertEquals(want, Ru.parseTime(t), t)
        assertNull(Ru.parseTime("2500"))
    }
}
