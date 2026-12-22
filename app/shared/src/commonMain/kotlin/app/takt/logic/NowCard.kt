package app.takt.logic

import androidx.compose.ui.graphics.toArgb
import app.takt.domain.model.EventSymbol
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import app.takt.ui.theme.Palette
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * What the Live Activity shows: the timed event going on right now (not done yet), with times as epoch seconds
 * so the lock screen counts down by itself, and a short line about the next one.
 */
data class NowCard(
    val eventId: String,
    val title: String,
    /** An SF Symbol name. */
    val symbol: String,
    val start: Long,
    val end: Long,
    /** 0xRRGGBB of the tile. */
    val color: Long,
    val next: String,
    /** A meeting being recorded: the timer counts up from [start]; [end] is where it stands while paused. */
    val recording: Boolean = false,
) {
    companion object {
        fun sfSymbol(s: EventSymbol): String = when (s) {
            EventSymbol.Calendar -> "calendar"
            EventSymbol.Book -> "book.fill"
            EventSymbol.Sport -> "figure.run"
            EventSymbol.Screen -> "video.fill"
            EventSymbol.Meal -> "fork.knife"
            EventSymbol.Work -> "briefcase.fill"
            EventSymbol.Leaf -> "leaf.fill"
            EventSymbol.Bolt -> "bolt.fill"
            EventSymbol.Bag -> "bag.fill"
            EventSymbol.Phone -> "phone.fill"
        }

        private fun epoch(d: LocalDate, minute: Int, zone: TimeZone): Long {
            val m = minute.coerceIn(0, 1440)
            val (day, mm) = if (m == 1440) app.takt.domain.time.Days.shift(d, 1) to 0 else d to m
            return LocalDateTime(day, LocalTime(mm / 60, mm % 60)).toInstant(zone).epochSeconds
        }

        /** The card for [today] at [minute] (minutes since midnight), or null when nothing is going on. */
        fun pick(events: List<TaktEvent>, today: LocalDate, minute: Int, zone: TimeZone): NowCard? {
            val timed = events.filter { it.date == today && it.startMinute != null && !it.done }
            val now = timed
                .filter { it.startMinute!! <= minute && minute < it.startMinute + it.durationMin }
                .minWithOrNull(compareBy({ it.startMinute!! + it.durationMin }, { it.title })) ?: return null
            val after = now.startMinute!! + now.durationMin
            val next = timed.filter { it.id != now.id && it.startMinute!! >= minOf(after, minute + 1) }
                .minWithOrNull(compareBy({ it.startMinute!! }, { it.title }))
            return NowCard(
                eventId = now.id,
                title = now.title.ifBlank { tr("Дело") },
                symbol = sfSymbol(now.symbol),
                start = epoch(today, now.startMinute, zone),
                end = epoch(today, after, zone),
                color = (Palette.fill(now.color).toArgb().toLong() and 0xFFFFFF),
                next = next?.let { tr("Дальше: {0} в {1}", it.title.ifBlank { tr("Дело") }, Ru.time(it.startMinute!!)) } ?: "",
            )
        }
    }
}
