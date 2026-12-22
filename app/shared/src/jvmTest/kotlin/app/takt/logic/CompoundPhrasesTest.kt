package app.takt.logic

import app.takt.domain.contracts.EventDraft
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.model.RepeatKind
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Iteration 4 §3: a phrase is read by its structure, not cut at every «и». The rule under test is general
 * ([Flow.SAME]): after «и / and», a time or a day with no action of its own is the same action again; a time said
 * first and joined by «и» to a task with its own time is that task at another time. Lists of things stay one task.
 */
class CompoundPhrasesTest {
    private val friday = LocalDate(2026, 12, 18)

    private fun parse(p: String) = CommandParser.parse(InterpretRequest(p, locale = "ru-RU", today = friday, selectedDay = friday, timeZone = "Europe/Kyiv", defaultDurationMin = 30, nowMinute = 420))
    private fun drafts(p: String): List<EventDraft> = parse(p).drafts

    @Test fun severalTimesOfOneAction() {
        for (p in listOf("принять лекарство утром и вечером в восемь", "прийняти ліки вранці і ввечері о восьмій", "take medicine in the morning and in the evening at eight")) {
            val d = drafts(p)
            assertEquals(2, d.size, p)
            assertEquals(d[0].title, d[1].title, p)
            assertEquals(listOf(480, 1200), d.map { it.startMinute }, p)
        }
        val calls = drafts("в 9 и в 14 созвон с командой")
        assertEquals(listOf("Созвон с командой", "Созвон с командой"), calls.map { it.title })
        assertEquals(listOf(540, 840), calls.map { it.startMinute })
    }

    @Test fun severalDaysOfOneAction() {
        for (p in listOf("позвонить маме сегодня и завтра", "подзвонити мамі сьогодні і завтра", "call mom today and tomorrow")) {
            val d = drafts(p)
            assertEquals(2, d.size, p)
            assertTrue(d.all { it.title.isNotBlank() }, p)
            assertEquals(listOf(friday, Days.shift(friday, 1)), d.map { it.date }, p)
        }
        val english = drafts("в понедельник и среду в 19 английский")
        assertEquals(listOf("Английский", "Английский"), english.map { it.title })
        assertEquals(listOf(LocalDate(2026, 12, 21), LocalDate(2026, 12, 23)), english.map { it.date })
        assertTrue(english.all { it.startMinute == 1140 && it.repeat == null })
    }

    @Test fun repeatingOnSeveralWeekdaysIsOneSeries() {
        for (p in listOf("каждый понедельник и четверг ходить в спортзал", "every monday and thursday gym")) {
            val d = drafts(p).single()
            assertEquals(RepeatKind.Weekly, d.repeat!!.kind, p)
            assertEquals(listOf(1, 4), d.repeat!!.days, p)
        }
    }

    @Test fun exceptionsShapeTheRepeat() {
        assertEquals(listOf(1, 2, 3, 4, 5, 7), drafts("каждый день кроме субботы зарядка").single().repeat!!.days)
        assertEquals(RepeatKind.Weekdays, drafts("каждый день в 7 зарядка, кроме выходных").single().repeat!!.kind)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), drafts("щодня крім неділі зарядка").single().repeat!!.days)
    }

    @Test fun aListOfThingsIsOneTask() {
        for (p in listOf("купить хлеб, молоко и яйца", "купити хліб, молоко і яйця", "buy bread, milk and eggs")) {
            assertEquals(1, drafts(p).size, p)
        }
    }

    @Test fun differentActionsAreDifferentTasks() {
        val d = drafts("утром проверить почту, а вечером ответить на письма")
        assertEquals(listOf("Проверить почту", "Ответить на письма"), d.map { it.title })
        val seq = drafts("сначала купить продукты, потом приготовить ужин")
        assertEquals(2, seq.size)
        assertTrue(seq[1].after, "the second goes after the first")
    }

    @Test fun optionalCommaStillEndsTheTask() {
        // A simulated user's «каждый день зарядка если успею, в четверг маникюр в 16» became «Зарядка маникюр» daily.
        val d = drafts("каждый день зарядка если успею, в четверг маникюр в 16")
        assertEquals(listOf("Зарядка", "Маникюр"), d.map { it.title })
        assertTrue(d[0].optional && d[0].repeat != null)
        assertNull(d[1].repeat)
        assertEquals(960, d[1].startMinute)
    }

    @Test fun conditionsGoWithTheTask() {
        for (p in listOf("если будет дождь, отменить пробежку", "якщо буде дощ, скасувати пробіжку", "if it rains, cancel the run")) {
            val d = drafts(p).single()
            assertTrue(d.condition != null, p)
        }
    }

    @Test fun negationCreatesNothing() {
        for (p in listOf("завтра не надо к врачу", "no need to call mom tomorrow")) {
            val r = parse(p)
            assertEquals(InterpretAction.None, r.action, p)
            assertTrue(r.drafts.isEmpty())
        }
    }

    @Test fun selfCorrectionKeepsTheLastWord() {
        assertEquals(660, drafts("в 10 планёрка, нет, в 11").single().startMinute)
    }
}
