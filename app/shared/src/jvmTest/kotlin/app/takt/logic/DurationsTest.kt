package app.takt.logic

import app.takt.Fixtures
import app.takt.logic.Durations.Source
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Iteration 4 §4: lengths from the words of a task, with a clear order of sources and honest «estimate» marks. */
class DurationsTest {
    private fun est(t: String) = Durations.estimate(t, null, 30)

    @Test fun saidAlwaysWins() {
        val e = Durations.estimate("Позвонить маме", 40, 30, rules = mapOf("name:позвонить маме" to 5), learn = true)
        assertEquals(Estimate(40, Source.Said), e.let { Estimate(it.minutes, it.source) })
        assertTrue(!e.estimated)
    }

    @Test fun kindsOfTasksInThreeLanguages() {
        for (t in listOf("Позвонить маме", "Подзвонити мамі", "Call mom")) assertEquals(15, est(t).minutes, t)
        for (t in listOf("Купить хлеб", "Купити хліб", "Buy bread")) assertEquals(15, est(t).minutes, t)
        for (t in listOf("Купить продукты", "Купити продукти", "Buy groceries")) assertEquals(45, est(t).minutes, t)
        for (t in listOf("Стоматолог", "Стоматолог", "Dentist")) assertEquals(60, est(t).minutes, t)
        for (t in listOf("Тренировка", "Тренування", "Gym")) assertEquals(60, est(t).minutes, t)
        for (t in listOf("Встреча с клиентом", "Зустріч з клієнтом", "Meeting with client")) assertEquals(45, est(t).minutes, t)
        for (t in listOf("Приготовить ужин", "Приготувати вечерю", "Cook dinner")) assertEquals(45, est(t).minutes, t)
        for (t in listOf("Написать отчёт", "Написати звіт", "Write the report")) assertEquals(90, est(t).minutes, t)
        assertEquals(5, est("Выпить таблетки от давления").minutes)
        for (t in listOf("Сдать отчёт", "Здати звіт", "Submit the report")) assertEquals(15, est(t).minutes, t)
        assertEquals(15, est("Стендап").minutes)
        assertTrue(est("Позвонить маме").let { it.source == Source.Kind && it.low == 10 && it.high == 15 })
    }

    @Test fun openEndedTasksAreNotGuessed() {
        // «На объект» is not half an hour, and not any other number the app could know.
        for (t in listOf("Объект", "Поехать на объект", "Поїхати на об'єкт", "На работу", "Drive to the site")) {
            val e = est(t)
            assertEquals(Source.Unknown, e.source, t)
            assertEquals(30, e.minutes, "the default is only a placeholder")
        }
    }

    @Test fun unknownWordsFallBackToTheDefault() {
        val e = est("Квартальная сверка")
        assertEquals(Source.Default, e.source)
        assertEquals(30, e.minutes)
        assertTrue(e.estimated)
    }

    @Test fun historyAndRulesOnlyWithConsent() {
        val past = listOf(
            Fixtures.event("Йога у Марины", 600, dur = 75, date = LocalDate(2026, 12, 1)),
            Fixtures.event("Йога у Марины", 600, dur = 90, date = LocalDate(2026, 12, 8)),
            Fixtures.event("Йога у Марины", 600, dur = 75, date = LocalDate(2026, 12, 15)),
        )
        assertEquals(Source.Kind, Durations.estimate("Йога у Марины", null, 30, history = past, learn = false).source)
        val learned = Durations.estimate("йога у марины", null, 30, history = past, learn = true)
        assertEquals(Source.History, learned.source)
        assertEquals(75, learned.minutes)
        val rule = Durations.estimate("Позвонить маме", null, 30, rules = mapOf("name:позвонить маме" to 40), learn = true)
        assertEquals(Estimate(40, Source.Rule), Estimate(rule.minutes, rule.source))
        // One past task is not a habit.
        assertEquals(Source.Kind, Durations.estimate("Йога у Марины", null, 30, history = past.take(1), learn = true).source)
    }

    private data class Estimate(val minutes: Int, val source: Source)
}
