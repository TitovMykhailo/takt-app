package app.takt.logic

import app.takt.Fixtures
import app.takt.domain.contracts.ReplanIntent
import app.takt.domain.contracts.ReplanKind
import app.takt.domain.time.Days
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** AUDIT (agents round, #4): «я задерживаюсь на час» with nothing left today offered nothing at all. */
class LateTomorrowTest {
    private val today = Fixtures.today
    private val tomorrow = Days.shift(today, 1)

    @Test fun nothingLeftTodayOffersToMoveTomorrow() {
        val events = listOf(
            Fixtures.event("Пробежка", 7 * 60, dur = 30, date = tomorrow),
            Fixtures.event("Почта", 8 * 60, dur = 30, date = tomorrow),
            Fixtures.event("Созвон с клиентом", 11 * 60, dur = 30, date = tomorrow).copy(fixed = true),
        )
        val p = Replanner.propose(ReplanIntent(ReplanKind.Late, 60), events, today, 21 * 60)
        assertEquals(listOf(8 * 60, 9 * 60), p.changes.map { it.after.startMinute })
        assertTrue(p.changes.all { it.after.date == tomorrow })
        assertTrue(p.changes.none { it.before.title == "Созвон с клиентом" }, "an agreed time never moves")
        assertTrue(p.notes.first().contains("завтрашние"))
    }

    @Test fun aBusyTodayStaysAboutToday() {
        val events = listOf(
            Fixtures.event("Отчёт", 15 * 60, dur = 60, date = today),
            Fixtures.event("Пробежка", 7 * 60, dur = 30, date = tomorrow),
        )
        val p = Replanner.propose(ReplanIntent(ReplanKind.Late, 60), events, today, 14 * 60)
        assertEquals(listOf(today), p.changes.map { it.after.date })
    }
}
