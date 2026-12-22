package app.takt.logic

import app.takt.domain.text.tr

import app.takt.domain.contracts.DayPlanner
import app.takt.domain.contracts.PlanProposal
import app.takt.domain.contracts.PlanRequest
import app.takt.domain.contracts.PlannedSlot
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate

/** Overlaps and validation (prototype/source/editor.js). */
object Conflicts {
    /** The first other timed event on the same day that intersects [x], or null. */
    fun overlap(x: TaktEvent, all: List<TaktEvent>): TaktEvent? {
        val s = x.startMinute ?: return null
        val e = s + x.durationMin
        return all.firstOrNull { y ->
            val ys = y.startMinute
            y.id != x.id && y.date == x.date && ys != null && s < ys + y.durationMin && e > ys
        }
    }

    /** Every overlapping pair among [drafts] and [existing], each pair named once (one alert lists them all). */
    fun pairs(drafts: List<TaktEvent>, existing: List<TaktEvent>): List<Pair<TaktEvent, TaktEvent>> {
        val out = mutableListOf<Pair<TaktEvent, TaktEvent>>()
        val all = existing + drafts
        for (x in drafts) {
            val o = overlap(x, all) ?: continue
            if (out.none { (a, b) -> setOf(a.id, b.id) == setOf(x.id, o.id) }) out += x to o
        }
        return out
    }

    /** Human message for the first problem, or null when the event can be saved. */
    fun invalid(x: TaktEvent): String? = when {
        x.title.isBlank() -> tr("Введи название.")
        x.durationMin !in 1..1440 -> tr("Длительность от 1 до 1440 минут.")
        x.startMinute != null && (x.startMinute < 0 || x.startMinute + x.durationMin > 1440) -> tr("Дело должно закончиться до конца дня.")
        else -> null
    }

    /** «В 10:30–11:30 уже есть «Б» — «А» наложится на него.» for the alert; several pairs are listed. */
    fun describe(pairs: List<Pair<TaktEvent, TaktEvent>>): String = pairs.singleOrNull()?.let { (a, b) ->
        tr("В {0} уже есть «{1}» — «{2}» наложится на него.", Ru.range(b), b.title, a.title)
    } ?: (tr("Совпадают по времени: ") + pairs.joinToString(", ") { (a, b) -> tr("«{0}» и «{1}» ({2})", a.title, b.title, Ru.range(b)) } + ".")

    /**
     * The nearest free start for [e] on its day, at or after the time asked (or before it when the evening is full),
     * keeping [gap] minutes from [others]; null when the day has no room. Nothing else moves.
     */
    fun freeSlot(e: TaktEvent, others: List<TaktEvent>, gap: Int = 10, nowMinute: Int? = null): Int? {
        val asked = e.startMinute ?: return null
        val busy = others.filter { it.id != e.id && it.date == e.date && it.startMinute != null }
        val p = LocalDayPlanner().propose(
            app.takt.domain.contracts.PlanRequest(
                e.date, busy, listOf(e.copy(startMinute = null)), 6 * 60, 23 * 60, gap, false, nowMinute = nowMinute,
                notBefore = mapOf(e.id to asked - gap),
            ),
        )
        return p.placed.firstOrNull()?.startMinute
    }
}

/**
 * Finds the first (or last) free minute for each flexible task, keeping [PlanRequest.gapMin] around every
 * occupied interval. Fixed events never move; tasks placed earlier occupy time for later ones.
 */
class LocalDayPlanner : DayPlanner {
    /**
     * Invariants (tested in `PlannerInvariantsTest`): fixed events never move; a placed task never overlaps anything
     * and keeps [PlanRequest.gapMin] around it; it starts on a 5-minute step, inside the day and not before now.
     * Tasks keep the order they were said in when the day allows; a task that does not fit is reported, never squeezed.
     */
    override fun propose(request: PlanRequest): PlanProposal {
        val r = request
        val from = roundUp(maxOf(r.dayStartMinute, r.nowMinute ?: 0), 5)
        val to = r.dayEndMinute
        data class Busy(val start: Int, val end: Int, val title: String)
        val occupied = r.fixed.mapNotNull { e -> e.startMinute?.let { Busy(it, it + e.durationMin, e.title) } }.toMutableList()
        val placed = mutableListOf<PlannedSlot>()
        val unplaced = mutableListOf<String>()
        val nowFloor = roundUp(r.nowMinute ?: 0, 5)
        fun free(i: Int, d: Int, lo: Int = from) = i >= lo && i + d <= to && occupied.all { y -> i + d + r.gapMin <= y.start || i >= y.end + r.gapMin }
        // «после него»: a task that follows a fixed event takes its slot first; one that follows a task goes right after it.
        val fixedIds = r.fixed.map { it.id }.toSet()
        val raw = r.tasks.filter { it.startMinute == null }
        val followers = raw.filter { r.follows[it.id] != null && r.follows[it.id] !in fixedIds }.toSet()
        val heads = raw.filter { r.follows[it.id] in fixedIds } + raw.filter { r.follows[it.id] !in fixedIds && it !in followers }
        val loose = heads.flatMap { t ->
            generateSequence(t) { lead -> followers.firstOrNull { r.follows[it.id] == lead.id } }.take(raw.size).toList()
        }.distinct().let { chained -> chained + raw.filter { it !in chained } }
        val span = (to - from).coerceAtLeast(0)
        var orderFrom = from
        loose.forEachIndexed { k, task ->
            val d = task.durationMin
            val prev = r.follows[task.id]?.let { id ->
                placed.firstOrNull { it.eventId == id }?.let { p -> p.startMinute + (r.tasks.firstOrNull { it.id == id }?.durationMin ?: 0) }
                    ?: r.fixed.firstOrNull { it.id == id }?.startMinute?.let { s -> s + r.fixed.first { it.id == id }.durationMin }
            }
            val after = (r.notBefore[task.id] ?: prev)?.let { roundUp(it + r.gapMin, 5) }
            val end = minOf(to, r.notAfter[task.id] ?: to)
            // «сразу после» an event that ends before the day window (gym 7–8, then a call): right after it, at 8:10, not at 9:00.
            val early = if (prev != null && r.notBefore[task.id] == null && after != null && after < from) maxOf(after, nowFloor) else null
            val grid = ((early ?: from)..(end - d)).filter { it % 5 == 0 }
            val found: Int? = when {
                r.preferLate -> grid.lastOrNull { free(it, d) }
                early != null -> grid.firstOrNull { it >= early && free(it, d, early) }
                    ?: grid.firstOrNull { free(it, d) }
                after != null -> grid.firstOrNull { it >= after && free(it, d) }
                    ?: grid.firstOrNull { free(it, d) }
                r.spread -> {
                    // Even anchors over what is left of the day: two tasks go near 12:00 and 18:00, not 9:00 and 9:40.
                    val anchor = from + ((k + 0.5) * span / loose.size).toInt()
                    val inOrder = grid.filter { it >= orderFrom && free(it, d) }
                    (inOrder.ifEmpty { grid.filter { free(it, d) } }).minWithOrNull(compareBy({ kotlin.math.abs(it - anchor) }, { it }))
                }
                else -> grid.firstOrNull { free(it, d) }
            }
            if (found == null) { unplaced += task.id; return@forEachIndexed }
            val start = found
            orderFrom = maxOf(orderFrom, start + d)
            val before = occupied.filter { it.end <= start }.maxByOrNull { it.end }
            val next = occupied.filter { it.start >= start + d }.minByOrNull { it.start }
            val reason = when {
                !r.preferLate && before != null -> tr("После «{0}», перерыв {1} мин", before.title, r.gapMin)
                r.preferLate && next != null -> tr("До «{0}», перерыв {1} мин", next.title, r.gapMin)
                r.preferLate -> tr("В конце дня, до {0}", Ru.time(to))
                else -> tr("С начала дня, с {0}", Ru.time(from))
            }
            placed += PlannedSlot(task.id, start, reason)
            occupied += Busy(start, start + d, task.title)
        }
        val explanation = buildString {
            append(
                when {
                    r.preferLate -> tr("Выбраны {0} свободные интервалы с {1} до {2}. ", tr("последние"), Ru.time(r.dayStartMinute), Ru.time(to))
                    r.spread -> tr("Дела распределены по дню с {0} до {1}, чтобы между ними было время. ", Ru.time(r.dayStartMinute), Ru.time(to))
                    else -> tr("Выбраны {0} свободные интервалы с {1} до {2}. ", tr("первые"), Ru.time(r.dayStartMinute), Ru.time(to))
                },
            )
            append(tr("Перерыв — {0} мин. Встречи остаются на месте.", r.gapMin))
            if (r.nowMinute != null && r.nowMinute > r.dayStartMinute) append(tr(" Время до {0} уже прошло.", Ru.time(from)))
        }
        return PlanProposal(placed, unplaced, explanation)
    }

    private fun roundUp(v: Int, step: Int) = (v + step - 1) / step * step
}

/** Statistics of a week (Monday first) or a month, from real data only. */
object Stats {
    enum class Period { Week, Month }

    class DayBar(val date: LocalDate, val total: Int, val done: Int)

    class Summary(
        val start: LocalDate,
        val end: LocalDate,
        val timed: Int,
        val done: Int,
        val scheduledMin: Int,
        val flexible: Int,
        val bars: List<DayBar>,
    ) {
        /** Percent of done timed events, or null for an empty period (no division by zero). */
        val percent: Int? get() = if (timed == 0) null else kotlin.math.round(done * 100.0 / timed).toInt()
        val maxPerDay: Int get() = maxOf(1, bars.maxOfOrNull { it.total } ?: 0)
    }

    fun summarize(events: List<TaktEvent>, day: LocalDate, period: Period): Summary {
        val start = if (period == Period.Week) Days.weekStart(day) else Days.monthStart(day)
        val n = if (period == Period.Week) 7 else Days.daysInMonth(start)
        val end = Days.shift(start, n - 1)
        val inRange = events.filter { it.date in start..end }
        val timed = inRange.filter { it.startMinute != null }
        val bars = (0 until n).map { i ->
            val d = Days.shift(start, i)
            val list = timed.filter { it.date == d }
            DayBar(d, list.size, list.count { it.done })
        }
        return Summary(start, end, timed.size, timed.count { it.done }, timed.sumOf { it.durationMin }, inRange.size - timed.size, bars)
    }

    /**
     * Days in a row with at least one done event, ending today — or yesterday, so an evening without ticks yet
     * does not break the streak.
     */
    fun streak(events: List<TaktEvent>, today: LocalDate): Int {
        val doneDays = events.filter { it.done }.map { it.date }.toSet()
        var d = if (today in doneDays) today else Days.shift(today, -1)
        var n = 0
        var missed = 0
        // One day off in a row is forgiven (it does not count, it does not break the run); two in a row end it.
        while (missed < 2) {
            if (d in doneDays) { n++; missed = 0 } else missed++
            d = Days.shift(d, -1)
        }
        return n
    }

    /**
     * Days up to [today] with at least one done task, in all time. It only adds up: a week away takes nothing off,
     * which is what Tik's rewards count (no streak to lose).
     */
    fun activeDays(events: List<TaktEvent>, today: LocalDate): Int = events.filter { it.done && it.date <= today }.map { it.date }.distinct().size

    /** The last day before [today] with something done, or null. */
    fun lastActiveBefore(events: List<TaktEvent>, today: LocalDate): LocalDate? = events.filter { it.done && it.date < today }.maxOfOrNull { it.date }

    /** The longest run up to [today], with the same rule: a single day off does not break it. */
    fun bestStreak(events: List<TaktEvent>, today: LocalDate): Int {
        val days = events.filter { it.done && it.date <= today }.map { it.date }.distinct().sorted()
        var best = 0
        var run = 0
        var prev: LocalDate? = null
        for (d in days) {
            run = if (prev != null && Days.shift(prev, 2) >= d) run + 1 else 1
            best = maxOf(best, run)
            prev = d
        }
        return best
    }

    /** Planned minutes per colour in [start]..[end] (events without time count their duration too), largest first. */
    fun byColor(events: List<TaktEvent>, start: LocalDate, end: LocalDate): List<Pair<app.takt.domain.model.EventColor, Int>> =
        events.filter { it.date in start..end }.groupBy { it.color }
            .map { (k, v) -> k to v.sumOf { it.durationMin } }
            .sortedByDescending { it.second }
}

/** Text from a photo: each non-empty line becomes a task, or the whole text one note. */
object PaperText {
    fun parts(text: String, oneNote: Boolean): List<String> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        return if (oneNote) listOf(t) else t.lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Title is the first line (up to 120 characters); the full text goes to the note when it is longer. */
    fun titleAndNote(part: String): Pair<String, String> {
        val title = part.lineSequence().first().trim().take(120)
        return title to if (part != title) part else ""
    }
}
