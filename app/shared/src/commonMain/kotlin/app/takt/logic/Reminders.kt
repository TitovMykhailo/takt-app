package app.takt.logic

import app.takt.domain.text.tr

import app.takt.domain.model.TaktEvent
import app.takt.domain.model.UserSettings
import app.takt.domain.text.Ru
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import app.takt.domain.time.Days
import kotlin.time.Instant

/**
 * One local notification. [id] is stable, so re-planning replaces instead of duplicating. [target] is what a tap
 * opens: «event:<id>», «day:<date>» or «page:<date>».
 */
data class Reminder(val id: String, val title: String, val body: String, val atEpochSec: Long, val target: String = "")

/**
 * Plans the local notifications: one soft reminder before each timed event, and a short «plan for the day»
 * in the morning on days that have events. Only the coming week and at most [LIMIT] (iOS keeps 64).
 */
object ReminderPlan {
    const val LIMIT = 60
    const val DAYS = 7

    fun build(events: List<TaktEvent>, s: UserSettings, now: Instant, zone: TimeZone, pages: List<app.takt.domain.model.DayPage> = emptyList()): List<Reminder> {
        val today = now.toLocalDateTime(zone).date
        val out = mutableListOf<Reminder>()
        val horizon = (0 until DAYS).map { Days.shift(today, it) }.toSet()
        val upcoming = events.filter { !it.done && it.date in horizon }
        if (s.remindBefore > 0) {
            for (e in upcoming) {
                val start = e.startMinute ?: continue
                // The real instant of the task minus the minutes: on the night the clocks change, «an hour before» is still an hour.
                val at = at(e.date, start, zone) - s.remindBefore * 60L
                if (at <= now.epochSeconds) continue
                val body = if (s.remindBefore >= 60) tr("Через {0}, в {1}", Ru.duration(s.remindBefore), Ru.time(start)) else tr("Через {0} мин, в {1}", s.remindBefore, Ru.time(start))
                out += Reminder("event-${e.id}", e.title.ifBlank { tr("Дело") }, body, at, "event:${e.id}")
            }
        }
        if (s.morningDigest) {
            for (d in horizon.sorted()) {
                val list = upcoming.filter { it.date == d }.sortedWith(compareBy({ it.startMinute ?: 1500 }, { it.title }))
                if (list.isEmpty()) continue
                val first = list.firstOrNull { it.startMinute != null }
                // Before the first event of the day, but not before 06:00.
                val minute = first?.startMinute?.let { minOf(s.morningMinute, maxOf(360, it - s.remindBefore - 15)) } ?: s.morningMinute
                val at = at(d, minute, zone)
                if (at <= now.epochSeconds) continue
                val body = Ru.capitalize(Ru.plural(list.size)) + (first?.let { tr(" · первое в {0}: {1}", Ru.time(it.startMinute!!), it.title) } ?: "")
                out += Reminder("day-$d", tr("План на день"), body, at, "day:$d")
            }
        }
        if (s.eveningDigest) {
            // «Как прошёл день?» once in the evening, on days that had events and no journal page yet,
            // after the last event ends.
            val written = pages.filter { !it.isEmpty }.map { it.date }.toSet()
            for (d in horizon.sorted()) {
                if (d in written) continue
                val list = events.filter { it.date == d }
                if (list.isEmpty()) continue
                val lastEnd = list.mapNotNull { e -> e.startMinute?.let { it + e.durationMin } }.maxOrNull() ?: 0
                if (lastEnd >= 23 * 60 + 30) continue
                val minute = maxOf(s.eveningMinute, lastEnd + 15)
                val at = at(d, minute, zone)
                if (at <= now.epochSeconds) continue
                val left = list.count { !it.done }
                val body = if (left > 0) tr("Отметь сделанное и запиши пару слов о дне") else tr("Всё сделано! Запиши пару слов о дне")
                out += Reminder("evening-$d", tr("Как прошёл день?"), body, at, "page:$d")
            }
        }
        // Event reminders matter most: when the week is too full, the digests give way first.
        return out.sortedWith(compareBy({ if (it.id.startsWith("event-")) 0 else 1 }, { it.atEpochSec })).take(LIMIT).sortedBy { it.atEpochSec }
    }

    private fun at(d: LocalDate, minute: Int, zone: TimeZone): Long {
        // A reminder before an event just after midnight falls on the previous day.
        val day = if (minute < 0) Days.shift(d, -1) else d
        val m = ((minute % 1440) + 1440) % 1440
        return LocalDateTime(day, LocalTime(m / 60, m % 60)).toInstant(zone).epochSeconds
    }
}
