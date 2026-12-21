package app.takt.logic

import app.takt.Fixtures.today
import app.takt.domain.contracts.DayPart
import app.takt.domain.contracts.ReplanIntent
import app.takt.domain.contracts.ReplanKind
import app.takt.domain.model.TaktEvent
import app.takt.domain.time.Days
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReplanTest {
    private fun ev(id: String, start: Int?, dur: Int = 30, fixed: Boolean = false, optional: Boolean = false, done: Boolean = false, important: Boolean = false, date: kotlinx.datetime.LocalDate = today) =
        TaktEvent(id, id, date, start, dur, "Europe/Kyiv", done = done, fixed = fixed, optional = optional, important = important)

    private val day = listOf(
        ev("Почта", 9 * 60, done = true),
        ev("Отчёт", 11 * 60, 60),
        ev("Созвон", 13 * 60, 30, fixed = true),
        ev("Спортзал", 13 * 60 + 40, 60),
        ev("Книга", 18 * 60, 30, optional = true),
        ev("Хлеб", null, 15),
    )

    private fun after(p: Replanner.Proposal) = p.applyTo(day)

    @Test
    fun lateShiftsTasksButNeverTheMeeting() {
        val p = Replanner.propose(ReplanIntent(ReplanKind.Late, 60), day, today, now = 10 * 60 + 30)
        val a = after(p).associateBy { it.id }
        assertEquals(13 * 60, a.getValue("Созвон").startMinute, "the meeting stays")
        // The hour of the report no longer fits before the meeting with a break, so it goes right after it, the gym after that.
        assertEquals(13 * 60 + 40, a.getValue("Отчёт").startMinute)
        assertEquals(14 * 60 + 50, a.getValue("Спортзал").startMinute)
        assertEquals(9 * 60, a.getValue("Почта").startMinute, "done stays")
        assertInvariants(day, after(p))
    }

    @Test
    fun aMeetingInsideTheDelayIsNamed() {
        val p = Replanner.propose(ReplanIntent(ReplanKind.Late, 60), day, today, now = 12 * 60 + 30)
        assertTrue(p.notes.any { "Созвон" in it && "опоздаешь" in it }, p.notes.toString())
    }

    @Test
    fun optionalGoesToTomorrowTheRestStays() {
        val p = Replanner.propose(ReplanIntent(ReplanKind.PostponeOptional, dayOffset = 1), day, today, now = 10 * 60)
        assertEquals(listOf("Книга"), p.changes.map { it.before.id })
        assertEquals(Days.shift(today, 1), p.changes.single().after.date)
    }

    @Test
    fun givingUpMovesTasksButNotMeetingsOrTodaysDeadlines() {
        val withDeadline = day + ev("Налоги", 20 * 60, 30).copy(deadline = today)
        val p = Replanner.propose(ReplanIntent(ReplanKind.GiveUpToday), withDeadline, today, now = 12 * 60)
        val moved = p.changes.map { it.before.id }.toSet()
        assertEquals(setOf("Спортзал", "Книга", "Хлеб"), moved)
        assertTrue(p.notes.any { "Созвон" in it }); assertTrue(p.notes.any { "Налоги" in it })
    }

    @Test
    fun endedEarlyPullsTheNextTasksUp() {
        val p = Replanner.propose(ReplanIntent(ReplanKind.EndedEarly), day, today, now = 11 * 60 + 20)
        val a = p.applyTo(day).associateBy { it.id }
        assertEquals(20, a.getValue("Отчёт").durationMin)
        assertEquals(13 * 60, a.getValue("Созвон").startMinute)
        assertInvariants(day, p.applyTo(day))
    }

    @Test
    fun aBreakIsAddedAndTasksMakeRoom() {
        val p = Replanner.propose(ReplanIntent(ReplanKind.Break, 30), day, today, now = 10 * 60 + 50, newId = { "pause" })
        val all = p.applyTo(day)
        val pause = all.single { it.id == "pause" }
        assertEquals(10 * 60 + 50, pause.startMinute)
        assertTrue(all.single { it.id == "Отчёт" }.startMinute!! >= 11 * 60 + 20 + 10)
        assertInvariants(day, all)
    }

    @Test
    fun freeingTheEveningMovesTasksOutOfIt() {
        val p = Replanner.propose(ReplanIntent(ReplanKind.Free, 120, part = DayPart.Evening), day, today, now = 10 * 60)
        val all = p.applyTo(day)
        val free = all.filter { it.date == today && it.startMinute != null && !it.done }
        val window = p.notes.last()
        assertTrue("Свободно" in window, window)
        // The 2 hours found contain nothing.
        val from = Regex("""(\d{2}):(\d{2})""").find(window)!!.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
        assertTrue(free.none { it.startMinute!! < from + 120 && from < it.startMinute!! + it.durationMin }, free.toString())
        assertInvariants(day, all)
    }

    @Test
    fun aDayOfMeetingsCannotBeFreed() {
        val busy = (17..22).map { h -> ev("Встреча $h", h * 60, 60, fixed = true) }
        val p = Replanner.propose(ReplanIntent(ReplanKind.Free, 120, part = DayPart.Evening), busy, today, now = 10 * 60)
        assertTrue(p.isEmpty)
        assertTrue(p.notes.single().contains("не двигаю"))
    }

    /** 1000 random days and every kind of change: the rules of [Replanner] hold. */
    @Test
    fun invariantsOnRandomDays() {
        val rnd = Random(7)
        repeat(1000) { n ->
            val events = (0 until rnd.nextInt(2, 14)).map { i ->
                val timed = rnd.nextInt(5) > 0
                ev("e$i", if (timed) rnd.nextInt(7 * 12, 22 * 12) * 5 else null, rnd.nextInt(1, 13) * 10,
                    fixed = rnd.nextInt(4) == 0, optional = rnd.nextInt(5) == 0, done = rnd.nextInt(8) == 0, important = rnd.nextInt(10) == 0)
            }
            val kind = ReplanKind.entries[n % ReplanKind.entries.size]
            val now = rnd.nextInt(8 * 12, 20 * 12) * 5
            val p = Replanner.propose(ReplanIntent(kind, rnd.nextInt(1, 13) * 10, part = DayPart.entries.random(rnd)), events, today, now, newId = { "new" })
            assertInvariants(events, p.applyTo(events), now, "$kind #$n")
        }
    }

    private fun assertInvariants(before: List<TaktEvent>, after: List<TaktEvent>, now: Int = 0, what: String = "") {
        val b = before.associateBy { it.id }
        assertEquals(after.size, after.map { it.id }.toSet().size, "no duplicates $what")
        assertTrue(before.all { e -> after.any { it.id == e.id } }, "nothing lost $what")
        for (a in after) {
            val o = b[a.id] ?: continue
            // «Встреча закончилась раньше» is the one thing that may shorten a fixed event: it ends, it never moves.
            if (o.fixed && what.startsWith("EndedEarly")) assertEquals(o.copy(durationMin = a.durationMin), a, "a fixed event only ends earlier $what")
            else if (o.fixed || o.done) assertEquals(o, a, "fixed and done never change $what")
            if (o.startMinute != null && o.startMinute + o.durationMin <= now && o.date == today && !o.fixed) assertEquals(o, a, "the past stays $what")
            if (a != o && a.date == today && a.startMinute != null) {
                assertEquals(0, a.startMinute % 5, "5-minute step $what")
                assertTrue(a.startMinute + a.durationMin <= 23 * 60, "inside the day $what")
            }
            if (o.deadline != null) assertTrue(a.date <= o.deadline, "deadline kept $what")
        }
        // A change never puts anything over a fixed event (an overlap that was already there may only shrink).
        val fixed = after.filter { it.fixed && it.startMinute != null && it.date == today }
        fun over(x: TaktEvent, f: TaktEvent) = x.id != f.id && x.date == f.date && x.startMinute != null && x.startMinute < f.startMinute!! + f.durationMin && f.startMinute < x.startMinute + x.durationMin
        for (a in after.filter { it.date == today && it.startMinute != null && b[it.id] != it }) {
            val o = b[a.id]
            for (f in fixed) if (over(a, f)) assertTrue(o != null && over(o, b[f.id] ?: f) && a.startMinute == o.startMinute && a.durationMin < o.durationMin, "${a.title} over ${f.title} $what")
        }
    }
}
