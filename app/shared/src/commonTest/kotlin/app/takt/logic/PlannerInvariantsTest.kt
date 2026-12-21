package app.takt.logic

import app.takt.Fixtures.event
import app.takt.Fixtures.today
import app.takt.domain.contracts.PlanRequest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the planner must never break, checked on thousands of random days, and how it spreads a spoken plan. */
class PlannerInvariantsTest {
    private val planner = LocalDayPlanner()

    @Test
    fun invariantsHoldOnRandomDays() {
        val rnd = Random(20261221)
        repeat(2000) { case ->
            val from = rnd.nextInt(0, 12) * 60
            val to = (from + rnd.nextInt(2, 14) * 60).coerceAtMost(1440)
            val gap = listOf(0, 5, 10, 15, 30)[rnd.nextInt(5)]
            val fixed = List(rnd.nextInt(0, 8)) { i ->
                val d = rnd.nextInt(1, 37) * 5
                event("Встреча $i", rnd.nextInt(0, (1440 - d) / 5) * 5 + rnd.nextInt(0, 5), d, id = "f$case-$i")
            }
            val tasks = List(rnd.nextInt(1, 9)) { i -> event("Дело $i", null, rnd.nextInt(1, 25) * 5, id = "t$case-$i") }
            val now = if (rnd.nextBoolean()) rnd.nextInt(0, 1440) else null
            val notBefore = if (rnd.nextInt(4) == 0) mapOf(tasks.last().id to rnd.nextInt(0, 1440)) else emptyMap()
            val late = rnd.nextInt(5) == 0
            val r = PlanRequest(today, fixed, tasks, from, to, gap, late, now, spread = rnd.nextBoolean(), notBefore = notBefore)
            val p = planner.propose(r)
            val where = "case $case: $r"
            // Every task is either placed or reported, once.
            assertEquals(tasks.map { it.id }.toSet(), (p.placed.map { it.eventId } + p.unplaced).toSet(), where)
            assertEquals(tasks.size, p.placed.size + p.unplaced.size, where)
            val placed = p.placed.map { s -> tasks.first { it.id == s.eventId }.copy(startMinute = s.startMinute) }
            for (x in placed) {
                val s = x.startMinute!!
                assertTrue(s % 5 == 0, "5-minute step, $where")
                assertTrue(s >= from && s + x.durationMin <= to, "inside the day, $where")
                if (now != null) assertTrue(s >= now, "not in the past, $where")
                for (y in fixed + placed) if (y.id != x.id) {
                    val ys = y.startMinute!!
                    assertTrue(s + x.durationMin + gap <= ys || s >= ys + y.durationMin + gap, "no overlap and the break kept: ${x.title} / ${y.title}, $where")
                }
            }
            // Deterministic: the same day gives the same plan.
            assertEquals(p, planner.propose(r), where)
        }
    }

    @Test
    fun aSpokenPlanIsSpreadNotPacked() {
        val tasks = listOf(event("Купить хлеб", null, 30, id = "a"), event("Позвонить маме", null, 30, id = "b"))
        val p = planner.propose(PlanRequest(today, listOf(event("Стоматолог", 600, 60, id = "s")), tasks, 540, 1260, 10, false, spread = true))
        val at = p.placed.associate { it.eventId to it.startMinute }
        // Two tasks over 9:00–21:00: near 12:00 and 18:00, in the order they were said, never 9:00 right before the dentist.
        assertEquals(720, at["a"])
        assertEquals(1080, at["b"])
    }

    @Test
    fun theOrderSaidIsKept() {
        val tasks = (1..5).map { event("Дело $it", null, 45, id = "t$it") }
        val p = planner.propose(PlanRequest(today, emptyList(), tasks, 540, 1260, 10, false, spread = true))
        assertEquals(tasks.map { it.id }, p.placed.sortedBy { it.startMinute }.map { it.eventId })
    }

    @Test
    fun afterSomethingStartsRightAfterIt() {
        // «В 10 стоматолог, после него зайти в аптеку».
        val dentist = event("Стоматолог", 600, 60, id = "s")
        val pharmacy = event("Аптека", null, 20, id = "p")
        val p = planner.propose(PlanRequest(today, listOf(dentist), listOf(pharmacy), 540, 1260, 10, false, spread = true, notBefore = mapOf("p" to 660)))
        assertEquals(670, p.placed.single().startMinute)
    }

    @Test
    fun afterAnotherTaskOfTheSamePlan() {
        // «Купить продукты, после этого приготовить ужин»: both untimed, the second waits for the first.
        val shop = event("Купить продукты", null, 40, id = "a")
        val cook = event("Приготовить ужин", null, 60, id = "b")
        val p = planner.propose(PlanRequest(today, emptyList(), listOf(shop, cook), 540, 1260, 10, false, spread = true, follows = mapOf("b" to "a")))
        val a = p.placed.first { it.eventId == "a" }.startMinute
        val b = p.placed.first { it.eventId == "b" }.startMinute
        assertEquals(a + 40 + 10, b)
    }

    @Test
    fun aChainAfterAMeetingLosesNothing() {
        val meeting = event("Встреча", 600, 60, id = "m")
        val a = event("Записать итоги", null, 20, id = "a")
        val b = event("Отправить письмо", null, 10, id = "b")
        val c = event("Обед", null, 40, id = "c")
        val p = planner.propose(PlanRequest(today, listOf(meeting), listOf(c, b, a), 540, 1260, 10, false, spread = true, follows = mapOf("a" to "m", "b" to "a")))
        assertEquals(setOf("a", "b", "c"), p.placed.map { it.eventId }.toSet())
        val at = p.placed.associate { it.eventId to it.startMinute }
        assertEquals(670, at["a"])
        assertEquals(700, at["b"])
    }

    @Test
    fun aDeadlineIsKept() {
        // «Сдать отчёт до 12:00» on a spread plan of three: the report ends by noon.
        val tasks = listOf(event("Почта", null, 30, id = "x"), event("Отчёт", null, 90, id = "r"), event("Звонок", null, 30, id = "y"))
        val p = planner.propose(PlanRequest(today, emptyList(), tasks, 540, 1260, 10, false, spread = true, notAfter = mapOf("r" to 720)))
        val r = p.placed.first { it.eventId == "r" }.startMinute
        assertTrue(r + 90 <= 720, "ends at ${r + 90}")
    }

    @Test
    fun aFullDayReportsInsteadOfSqueezing() {
        val wall = event("Весь день", 540, 720, id = "w")
        val p = planner.propose(PlanRequest(today, listOf(wall), listOf(event("Ещё дело", null, 30, id = "x")), 540, 1260, 10, false, spread = true))
        assertEquals(listOf("x"), p.unplaced)
    }

    @Test
    fun thousandsOfEventsArePlannedQuickly() {
        val fixed = (0 until 3000).map { event("Встреча $it", (it % 280) * 5, 5, id = "f$it") }
        val tasks = (0 until 50).map { event("Дело $it", null, 15, id = "t$it") }
        val t0 = kotlin.time.TimeSource.Monotonic.markNow()
        planner.propose(PlanRequest(today, fixed, tasks, 0, 1440, 0, false, spread = true))
        val ms = t0.elapsedNow().inWholeMilliseconds
        println("PLANNER 3000 fixed + 50 tasks: $ms ms")
        assertTrue(ms < 5000, "took $ms ms")
    }
}
