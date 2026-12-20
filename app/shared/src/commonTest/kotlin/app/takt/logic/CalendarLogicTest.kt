package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.event
import app.takt.Fixtures.today
import app.takt.domain.contracts.PlanRequest
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalendarLogicTest {
    @Test
    fun overlapsAndPairs() {
        val day = Fixtures.demoDay()
        val lunch = day.first { it.title == "Обед с Лизой" }
        val x = event("Звонок", 800, 30)
        assertEquals(lunch.id, Conflicts.overlap(x, day)?.id)
        assertNull(Conflicts.overlap(event("После", 840, 30), day), "touching ends do not overlap")
        assertNull(Conflicts.overlap(event("Без времени", null), day))
        assertNull(Conflicts.overlap(event("Завтра", 800, date = Days.shift(today, 1)), day))
        val a = event("А", 600, 60)
        val b = event("Б", 630, 60)
        val pairs = Conflicts.pairs(listOf(a, b), emptyList())
        assertEquals(1, pairs.size, "each pair is named once")
        assertEquals("В 10:30–11:30 уже есть «Б». Сохранить «А» всё равно?", Conflicts.describe(pairs))
    }

    @Test
    fun validation() {
        assertEquals("Введи название.", Conflicts.invalid(event(" ", 600)))
        assertEquals("Длительность от 1 до 1440 минут.", Conflicts.invalid(event("X", 600, 0)))
        assertEquals("Длительность от 1 до 1440 минут.", Conflicts.invalid(event("X", 600, -5)))
        assertEquals("Событие должно закончиться до конца дня.", Conflicts.invalid(event("X", 1430, 30)))
        assertNull(Conflicts.invalid(event("X", 0, 1440)))
        assertNull(Conflicts.invalid(event("X", null, 1440)))
    }

    private fun plan(tasks: List<app.takt.domain.model.TaktEvent>, late: Boolean = false, now: Int? = null, gap: Int = 10, from: Int = 540, to: Int = 1260) =
        LocalDayPlanner().propose(PlanRequest(today, Fixtures.demoDay().filter { it.startMinute != null }, tasks, from, to, gap, late, now))

    @Test
    fun plannerKeepsMeetingsAndGaps() {
        val day = Fixtures.demoDay()
        val tasks = day.filter { it.startMinute == null }
        val p = plan(tasks)
        assertEquals(2, p.placed.size)
        // With 10 minutes around meetings the first window is 12:10–12:50 (after «Планёрка», before lunch).
        val placed = p.placed.associate { it.eventId to it.startMinute }
        val fixed = day.filter { it.startMinute != null }
        val proposed = tasks.map { it.copy(startMinute = placed[it.id]) }
        for (x in proposed) {
            assertNotNull(x.startMinute)
            assertNull(Conflicts.overlap(x, fixed + proposed), "${x.title} overlaps")
            for (y in fixed + proposed) if (y.id != x.id) {
                val gapOk = x.startMinute!! + x.durationMin + 10 <= y.startMinute!! || x.startMinute!! >= y.startMinute!! + y.durationMin + 10
                assertTrue(gapOk, "${x.title} keeps the break to ${y.title}")
            }
        }
        assertEquals(720 + 10, placed[tasks[0].id], "first free slot after «Планёрка» with a 10 min break")
        assertEquals(840 + 10, placed[tasks[1].id], "the 30 min task no longer fits before lunch")
        assertTrue(p.placed.first().reason.contains("Планёрка"))
        assertTrue(p.placed.last().reason.contains("Обед с Лизой"))
        assertTrue(p.explanation.contains("Встречи остаются на месте"))
    }

    @Test
    fun plannerLateAndNowAndUnplaced() {
        val tasks = Fixtures.demoDay().filter { it.startMinute == null }
        val late = plan(tasks, late = true)
        assertEquals(1260 - 20, late.placed.first().startMinute)
        val now = plan(tasks, now = 16 * 60 + 47)
        assertTrue(now.placed.all { it.startMinute >= 16 * 60 + 50 }, "nothing before now (rounded up to 5 min)")
        val huge = plan(listOf(event("Марафон", null, 600)))
        assertEquals(1, huge.unplaced.size)
        assertTrue(huge.placed.isEmpty())
    }

    @Test
    fun statsWeekMonthAndEmpty() {
        val events = Fixtures.demoDay() + event("Плавание", 960, 45, date = Days.shift(today, -1), done = true)
        val w = Stats.summarize(events, today, Stats.Period.Week)
        assertEquals(LocalDate(2026, 12, 14), w.start, "weeks start on Monday")
        assertEquals(7, w.timed)
        assertEquals(2, w.done)
        assertEquals(29, w.percent)
        assertEquals(2, w.flexible)
        assertEquals(60 + 45 + 30 + 60 + 90 + 60 + 45, w.scheduledMin)
        assertEquals(7, w.bars.size)
        val m = Stats.summarize(events, today, Stats.Period.Month)
        assertEquals(31, m.bars.size)
        val empty = Stats.summarize(emptyList(), LocalDate(2027, 2, 10), Stats.Period.Month)
        assertNull(empty.percent, "no division by zero")
        assertEquals(28, empty.bars.size)
        assertEquals(1, empty.maxPerDay)
    }

    @Test
    fun ocrByLines() {
        assertEquals(listOf("В аптеку", "За посылкой"), PaperText.parts("  В аптеку\n\n За посылкой \r\n", oneNote = false))
        assertEquals(listOf("В аптеку\n\n За посылкой"), PaperText.parts("  В аптеку\n\n За посылкой \r\n".replace("\r", ""), oneNote = true))
        assertEquals(emptyList(), PaperText.parts(" \n ", oneNote = false))
        val (title, note) = PaperText.titleAndNote("Купить\nмолоко")
        assertEquals("Купить" to "Купить\nмолоко", title to note)
        assertEquals("Одно" to "", PaperText.titleAndNote("Одно"))
    }

    @Test
    fun stickers() {
        var list = emptyList<app.takt.domain.model.Decal>()
        repeat(8) { list = StickerOps.add(list, "star", "s$it")!! }
        assertNull(StickerOps.add(list, "star", "s9"), "at most 8 per event")
        list = StickerOps.move(list, "s0", 130.0, -4.0)
        assertEquals(100.0 to 0.0, list[0].x to list[0].y)
        repeat(10) { list = StickerOps.resize(list, "s0", 1) }
        assertEquals(2.0, list[0].s)
        repeat(10) { list = StickerOps.resize(list, "s0", -1) }
        assertEquals(0.6, list[0].s)
        list = StickerOps.rotate(list, "s0", 1)
        assertEquals(6, list[0].r)
        repeat(12) { list = StickerOps.rotate(list, "s0", 1) }
        assertEquals(-174, list[0].r, "normalised to −180..179")
        assertEquals("Звезда: 100% слева, 0% сверху, размер 60%, поворот -174°", StickerOps.describe(list[0]))
    }
}
