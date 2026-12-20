package app.takt.logic

import app.takt.domain.model.CalendarData
import app.takt.domain.model.Repeat
import app.takt.domain.model.RepeatKind
import app.takt.domain.model.Series
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate

/**
 * Repeating events as ordinary events: a [Series] makes occurrences [HORIZON] days ahead, so the day and month
 * screens, reminders, the widget, the phone calendar sync and export see nothing special.
 * New occurrences copy the latest one; a deleted occurrence never comes back (only days after filledTo are made).
 */
object Recurrence {
    const val HORIZON = 60

    private val shortDays = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")

    /** The ISO weekday (1 = Monday). */
    fun iso(d: LocalDate): Int = d.dayOfWeek.ordinal + 1

    fun occurs(r: Repeat, start: LocalDate, d: LocalDate): Boolean {
        if (d < start) return false
        r.until?.let { if (d > it) return false }
        return when (r.kind) {
            RepeatKind.Daily -> true
            RepeatKind.Weekdays -> iso(d) <= 5
            RepeatKind.Weekly -> iso(d) in r.days.ifEmpty { listOf(iso(start)) }
            RepeatKind.Monthly -> d.day == start.day
        }
    }

    /** The first day on or after [from] that the repeat falls on (for Monthly and plain weekly: [from] itself). */
    fun first(r: Repeat, from: LocalDate): LocalDate {
        var d = from
        repeat(7) { if (occurs(r.copy(until = null), from, d)) return d; d = Days.shift(d, 1) }
        return from
    }

    /** «Каждый день», «По будням», «Каждую неделю: Вт, Чт», «Каждый месяц, 5-го». */
    fun describe(r: Repeat, start: LocalDate): String {
        val base = when (r.kind) {
            RepeatKind.Daily -> tr("Каждый день")
            RepeatKind.Weekdays -> tr("По будням")
            RepeatKind.Weekly -> {
                val days = r.days.ifEmpty { listOf(iso(start)) }.sorted()
                if (days == listOf(6, 7)) tr("По выходным")
                else if (days.size == 1) tr("Каждую неделю, {0}", Ru.weekdayOf(kotlinx.datetime.DayOfWeek.entries[days[0] - 1]))
                else tr("Каждую неделю: {0}", days.joinToString(", ") { tr(shortDays[it - 1]) })
            }
            RepeatKind.Monthly -> tr("Каждый месяц, {0}-го", start.day)
        }
        return r.until?.let { tr("{0}, до {1}", base, Ru.dayMonth(it)) } ?: base
    }

    /** The choices of the editor, for an event on [d]. */
    fun choices(d: LocalDate): List<Repeat?> = listOf(
        null,
        Repeat(RepeatKind.Daily),
        Repeat(RepeatKind.Weekdays),
        Repeat(RepeatKind.Weekly, listOf(iso(d))),
        Repeat(RepeatKind.Monthly),
    )

    fun label(r: Repeat?, d: LocalDate): String = if (r == null) tr("Не повторять") else describe(r, d)

    /** Starts a series with [first] as its first occurrence and fills it up to today + [HORIZON]. */
    fun start(data: CalendarData, first: TaktEvent, repeat: Repeat, today: LocalDate, newId: () -> String): CalendarData {
        val id = newId()
        val e = first.copy(seriesId = id)
        val s = Series(id, repeat, first.date, first.date)
        val events = data.events.filter { it.id != first.id } + e
        return fill(data.copy(events = events, series = data.series + s), today, newId)
    }

    /** Makes the occurrences that came into the horizon; drops series that ended or lost all their events. */
    fun fill(data: CalendarData, today: LocalDate, newId: () -> String): CalendarData {
        if (data.series.isEmpty()) return data
        val end = Days.shift(today, HORIZON)
        val added = mutableListOf<TaktEvent>()
        val kept = mutableListOf<Series>()
        var changed = false
        for (s in data.series) {
            val own = data.events.filter { it.seriesId == s.id }
            val template = own.maxWithOrNull(compareBy({ it.date }, { it.startMinute ?: -1 }))
            if (template == null) { changed = true; continue }
            val last = s.repeat.until?.let { minOf(it, end) } ?: end
            if (s.filledTo >= last) { kept += s; continue }
            var d = Days.shift(s.filledTo, 1)
            while (d <= last) {
                if (occurs(s.repeat, s.start, d) && own.none { it.date == d }) {
                    added += template.copy(id = newId(), date = d, done = false)
                }
                d = Days.shift(d, 1)
            }
            kept += s.copy(filledTo = last)
            changed = true
        }
        return if (changed) data.copy(events = data.events + added, series = kept) else data
    }

    fun seriesOf(data: CalendarData, e: TaktEvent): Series? = data.series.firstOrNull { it.id == e.seriesId && e.seriesId.isNotEmpty() }

    /** Removes [e] and every later occurrence; the series ends the day before. */
    fun deleteFollowing(data: CalendarData, e: TaktEvent): CalendarData {
        val s = seriesOf(data, e) ?: return data.copy(events = data.events.filter { it.id != e.id })
        val until = Days.shift(e.date, -1)
        return data.copy(
            events = data.events.filter { !(it.seriesId == s.id && it.date >= e.date) },
            series = if (until < s.start) data.series.filter { it.id != s.id } else data.series.map { if (it.id == s.id) it.copy(repeat = it.repeat.copy(until = until)) else it },
        )
    }

    /** Keeps [e] as the last occurrence: later ones go, nothing new is made. */
    fun stopAfter(data: CalendarData, e: TaktEvent): CalendarData {
        val s = seriesOf(data, e) ?: return data
        return data.copy(
            events = data.events.filter { !(it.seriesId == s.id && it.date > e.date) },
            series = data.series.map { if (it.id == s.id) it.copy(repeat = it.repeat.copy(until = e.date)) else it },
        )
    }

    /**
     * «Это и следующие»: [after] replaces [before], and later occurrences take its title, time, length, colour,
     * pictogram, note and people (each keeps its own day, done mark and stickers).
     */
    fun applyFollowing(data: CalendarData, before: TaktEvent, after: TaktEvent): CalendarData {
        val s = seriesOf(data, before)
        return data.copy(events = data.events.map { x ->
            when {
                x.id == after.id -> after
                s != null && x.seriesId == s.id && x.date > before.date -> x.copy(
                    title = after.title, startMinute = after.startMinute, durationMin = after.durationMin,
                    color = after.color, symbol = after.symbol, note = after.note, people = after.people,
                )
                else -> x
            }
        })
    }
}
