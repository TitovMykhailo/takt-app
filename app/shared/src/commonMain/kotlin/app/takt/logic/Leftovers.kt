package app.takt.logic

import app.takt.domain.model.CalendarData
import app.takt.domain.model.TaktEvent
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate

/**
 * «Хвосты»: what was planned for the last days and not marked done. The day offers to carry them to today
 * (or to say they were done after all), so nothing quietly disappears into the past.
 */
object Leftovers {
    /** How far back the day looks. */
    const val DAYS = 3

    /**
     * Undone single events of the [DAYS] days before [today]; repeating ones (a series comes again anyway) and
     * meetings (they happened) are left out. The oldest first.
     */
    fun find(data: CalendarData, today: LocalDate): List<TaktEvent> {
        val from = Days.shift(today, -DAYS)
        val meetings = data.meetings.map { it.eventId }.toSet()
        return data.events
            .filter { it.date >= from && it.date < today && !it.done && it.seriesId.isEmpty() && it.id !in meetings }
            .sortedWith(compareBy({ it.date }, { it.startMinute ?: Int.MAX_VALUE }))
    }

    /**
     * [e] moved to [today]: its time stays when it is still ahead ([nowMinute]) and free among [others];
     * otherwise it goes to «Без времени», where «Спланировать день» finds it a place.
     */
    fun carry(e: TaktEvent, today: LocalDate, nowMinute: Int, others: List<TaktEvent>): TaktEvent {
        val moved = e.copy(date = today)
        val start = e.startMinute ?: return moved
        val keeps = start >= nowMinute && Conflicts.overlap(moved, others.filter { it.date == today && it.id != e.id }) == null
        return if (keeps) moved else moved.copy(startMinute = null)
    }
}
