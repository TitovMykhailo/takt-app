package app.takt.logic

import app.takt.domain.contracts.DayPart
import app.takt.domain.contracts.ReplanIntent
import app.takt.domain.contracts.ReplanKind
import app.takt.domain.model.EventSymbol
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate

/**
 * A change of the whole day as a proposal: what moves where, what is added, what stays and why. Nothing is saved
 * here; the app shows the proposal and applies it only when the person agrees (with undo).
 *
 * Invariants (tested in `ReplanTest`):
 * - fixed events ([TaktEvent.fixed]) never move, and nothing is put over them;
 * - done events and the past do not change;
 * - nothing is moved past its [TaktEvent.deadline]; urgent tasks never leave today without being listed;
 * - moved tasks keep their order and the gap between them, start on a 5-minute step and end by [dayEnd];
 * - what does not fit today goes to the next day without a time (to the inbox of that day), never squeezed;
 * - no event is duplicated or lost: each id appears once in [Proposal.after].
 */
object Replanner {
    class Change(val before: TaktEvent, val after: TaktEvent)

    class Proposal(
        val intent: ReplanIntent,
        /** Moved or shortened events, in the order of the day. */
        val changes: List<Change>,
        /** New events (a break). */
        val added: List<TaktEvent> = emptyList(),
        /** Short notes: what stays and why («Созвон в 15:00 не двигаю»). */
        val notes: List<String> = emptyList(),
    ) {
        val isEmpty: Boolean get() = changes.isEmpty() && added.isEmpty()
        /** Every event after the change, by id. */
        fun applyTo(events: List<TaktEvent>): List<TaktEvent> {
            val byId = changes.associate { it.before.id to it.after }
            return events.map { byId[it.id] ?: it } + added
        }
    }

    private fun step5(m: Int) = (m + 4) / 5 * 5

    /** The first start at or after [from] where [e] fits between [busy] with [gap] around, ending by [end]. */
    private fun place(e: TaktEvent, from: Int, busy: List<TaktEvent>, end: Int, gap: Int): Int? {
        var s = step5(from)
        val list = busy.filter { it.startMinute != null }.sortedBy { it.startMinute }
        while (s + e.durationMin <= end) {
            val clash = list.firstOrNull { b ->
                val bs = b.startMinute!!; val be = bs + b.durationMin
                s < be + gap && bs < s + e.durationMin + gap
            } ?: return s
            s = step5(clash.startMinute!! + clash.durationMin + gap)
        }
        return null
    }

    private fun overlaps(e: TaktEvent, others: List<TaktEvent>): Boolean {
        val s = e.startMinute ?: return false
        return others.any { o -> o.id != e.id && o.date == e.date && o.startMinute != null && s < o.startMinute + o.durationMin && o.startMinute < s + e.durationMin }
    }

    /** [e] to [day]: its time stays when free there, otherwise it waits on that day without a time. */
    private fun toDay(e: TaktEvent, day: LocalDate, all: List<TaktEvent>): TaktEvent {
        val moved = e.copy(date = day)
        return if (moved.startMinute != null && overlaps(moved, all.filter { it.date == day && it.id != e.id })) moved.copy(startMinute = null) else moved
    }

    fun propose(
        intent: ReplanIntent,
        events: List<TaktEvent>,
        today: LocalDate,
        now: Int,
        dayEnd: Int = 23 * 60,
        gap: Int = 10,
        newId: () -> String = { "break-" + now },
        zone: String = "Europe/Kyiv",
    ): Proposal {
        val day = events.filter { it.date == today && !it.done }
        val tomorrow = Days.shift(today, 1)
        val notes = mutableListOf<String>()
        fun fixedNote(e: TaktEvent) = tr("«{0}» в {1} не двигаю — время согласовано.", e.title, Ru.time(e.startMinute ?: 0))

        // Shifts movable tasks from [from] onwards to start no earlier than their time + [delta], around [busy].
        fun shift(delta: Int, extraBusy: List<TaktEvent>, on: LocalDate = today, from: Int = now): List<Change> {
            val list = if (on == today) day else events.filter { it.date == on && !it.done }
            val movable = list.filter { !it.fixed && it.startMinute != null && it.startMinute + it.durationMin > from }.sortedBy { it.startMinute }
            // Everything that does not move keeps its place, done events and fixed ones included.
            val ids = movable.map { it.id }.toSet()
            val busy = (events.filter { it.date == on && it.startMinute != null && it.id !in ids } + extraBusy).toMutableList()
            val out = mutableListOf<Change>()
            var floor = step5(from)
            for (e in movable) {
                val want = maxOf(e.startMinute!! + delta, floor)
                val s = place(e, want, busy, dayEnd, gap)
                val after = if (s != null) e.copy(startMinute = s)
                else if (on != today || e.important || (e.deadline != null && e.deadline <= on)) {
                    notes += if (on == today) tr("«{0}» не помещается сегодня, но его срок — сегодня. Оставил как было.", e.title)
                        else tr("«{0}» не помещается в этот день — оставил как было.", e.title)
                    busy += e; continue
                } else toDay(e, tomorrow, events)
                if (after.startMinute != null && after.date == on) { busy += after; floor = after.startMinute + after.durationMin + gap }
                if (after != e) out += Change(e, after)
            }
            return out
        }

        return when (intent.kind) {
            ReplanKind.Late -> {
                val m = intent.minutes.coerceIn(5, 600)
                day.filter { it.fixed && it.startMinute != null && it.startMinute in now until now + m }.forEach { notes += tr("«{0}» в {1} не сдвинется — предупреди, что опоздаешь.", it.title, Ru.time(it.startMinute ?: 0)) }
                day.filter { it.fixed && it.startMinute != null && it.startMinute >= now + m }.take(2).forEach { notes += fixedNote(it) }
                val changes = shift(m, emptyList())
                // Nothing left today («я задерживаюсь» said in the evening, or before a day off): the delay is about
                // tomorrow morning — offer to move tomorrow's tasks, still only as a preview.
                if (changes.isEmpty() && day.none { it.startMinute != null && it.startMinute + it.durationMin > now }) {
                    val next = shift(m, emptyList(), tomorrow, 0)
                    if (next.isNotEmpty()) {
                        notes += tr("Сегодня дальше дел нет. Могу сдвинуть завтрашние на {0}:", Ru.duration(m))
                        events.filter { it.date == tomorrow && it.fixed && it.startMinute != null }.take(2).forEach { notes += fixedNote(it) }
                        return Proposal(intent, next, notes = notes)
                    }
                    notes += tr("Сегодня дальше дел нет, и завтра сдвигать нечего.")
                }
                Proposal(intent, changes, notes = notes)
            }
            ReplanKind.Break -> {
                val m = intent.minutes.coerceIn(5, 180)
                val start = step5(now)
                // A break never goes over a fixed meeting: it ends before one or starts after it.
                val fixedNow = events.filter { it.date == today && it.fixed && it.startMinute != null }
                val placeAt = place(TaktEvent("", tr("Перерыв"), today, null, m, zone), start, fixedNow, dayEnd, 0)
                if (placeAt == null) return Proposal(intent, emptyList(), notes = listOf(tr("До конца дня нет места для перерыва без встреч.")))
                val pause = TaktEvent(newId(), tr("Перерыв"), today, placeAt, m, zone, symbol = EventSymbol.Leaf)
                if (placeAt > start) notes += tr("Сейчас идёт встреча — перерыв сразу после неё.")
                Proposal(intent, shift(0, listOf(pause)), added = listOf(pause), notes = notes)
            }
            ReplanKind.PostponeOptional -> {
                val target = Days.shift(today, intent.dayOffset.coerceIn(1, 7))
                val list = day.filter { it.optional && !it.fixed && (it.startMinute == null || it.startMinute >= now) }
                if (list.isEmpty()) notes += tr("Сегодня нет дел с пометкой «если будет время».")
                Proposal(intent, list.map { Change(it, toDay(it, target, events)) }, notes = notes)
            }
            ReplanKind.GiveUpToday -> {
                val left = day.filter { it.startMinute == null || it.startMinute + it.durationMin > now }
                val out = mutableListOf<Change>()
                for (e in left.sortedBy { it.startMinute ?: Int.MAX_VALUE }) {
                    when {
                        e.fixed -> notes += fixedNote(e)
                        e.deadline != null && e.deadline <= today -> notes += tr("«{0}» — срок сегодня, оставил.", e.title)
                        else -> out += Change(e, toDay(e, tomorrow, events + out.map { it.after }))
                    }
                }
                if (out.isNotEmpty()) notes += tr("Завтра это будет в плане — без спешки.")
                Proposal(intent, out, notes = notes)
            }
            ReplanKind.EndedEarly -> {
                val current = day.filter { it.startMinute != null && it.startMinute <= now && now < it.startMinute + it.durationMin }
                    .maxByOrNull { if (it.fixed) 1 else 0 }
                    ?: return Proposal(intent, emptyList(), notes = listOf(tr("Сейчас по плану ничего не идёт.")))
                val ended = current.copy(durationMin = maxOf(5, now - current.startMinute!!))
                val out = mutableListOf(Change(current, ended))
                // Pull the tasks up to the next fixed event earlier, keeping their order.
                val nextFixed = day.filter { it.fixed && it.id != current.id && it.startMinute != null && it.startMinute > now }.minOfOrNull { it.startMinute!! } ?: dayEnd
                val busy = events.filter { it.date == today && it.startMinute != null && it.id != current.id && (it.fixed || it.done || it.startMinute >= nextFixed) }.toMutableList()
                var from = step5(now + gap)
                for (e in day.filter { !it.fixed && it.id != current.id && it.startMinute != null && it.startMinute > now && it.startMinute < nextFixed }.sortedBy { it.startMinute }) {
                    val s = place(e, from, busy, minOf(dayEnd, nextFixed), gap) ?: continue
                    if (s < e.startMinute!!) { val a = e.copy(startMinute = s); out += Change(e, a); busy += a; from = s + e.durationMin + gap }
                    else { busy += e; from = e.startMinute + e.durationMin + gap }
                }
                if (out.size == 1) notes += tr("Освободилось {0} мин — можно взять дело из «Входящих».", current.startMinute + current.durationMin - now)
                Proposal(intent, out, notes = notes)
            }
            ReplanKind.Free -> {
                val m = intent.minutes.coerceIn(15, 600)
                val part = intent.part
                val lo = step5(maxOf(now, part?.from ?: now))
                val hi = minOf(dayEnd, part?.to ?: dayEnd)
                val timed = day.filter { it.startMinute != null }
                var best: Pair<Int, List<TaktEvent>>? = null
                var bestCost = Int.MAX_VALUE
                var s = lo
                while (s + m <= hi) {
                    val blockers = timed.filter { it.startMinute!! < s + m && s < it.startMinute + it.durationMin }
                    if (blockers.none { it.fixed }) {
                        val cost = blockers.sumOf { it.durationMin }
                        if (cost < bestCost) { bestCost = cost; best = s to blockers }
                        if (cost == 0) break
                    }
                    s += 15
                }
                val (at, blockers) = best ?: return Proposal(intent, emptyList(), notes = listOf(
                    tr("Не получится освободить {0} мин {1}: там встречи, которые я не двигаю.", m, partWord(part)),
                ))
                val window = TaktEvent("window", "", today, at, m, zone)
                val busy = (events.filter { it.date == today && it.startMinute != null && it !in blockers } + window).toMutableList()
                val out = mutableListOf<Change>()
                for (e in blockers.sortedBy { it.startMinute }) {
                    val p = place(e, at + m + gap, busy, dayEnd, gap) ?: place(e, step5(now), busy, at - gap, gap)
                    val a = if (p != null) e.copy(startMinute = p) else toDay(e, tomorrow, events)
                    if (a.date == today) busy += a
                    out += Change(e, a)
                }
                notes += tr("Свободно с {0} до {1}.", Ru.time(at), Ru.time(at + m))
                Proposal(intent, out, notes = notes)
            }
        }
    }

    private fun partWord(p: DayPart?): String = when (p) {
        DayPart.Morning -> tr("утром"); DayPart.Afternoon -> tr("днём"); DayPart.Evening -> tr("вечером"); DayPart.Night -> tr("ночью"); null -> tr("сегодня")
    }

    /** One line for the proposal screen: «Спортзал: 18:00 → 19:00», «Купить продукты → завтра». */
    fun describe(c: Change, today: LocalDate): String {
        val a = c.after; val b = c.before
        val time = { e: TaktEvent -> e.startMinute?.let(Ru::time) ?: tr("без времени") }
        return when {
            a.date != b.date -> (if (a.date == Days.shift(today, 1)) tr("на завтра") else Ru.dayMonth(a.date)) + ", " + time(a)
            a.durationMin != b.durationMin && a.startMinute == b.startMinute -> tr("закончилось в {0}", Ru.time((a.startMinute ?: 0) + a.durationMin))
            else -> time(b) + " → " + time(a)
        }
    }
}
