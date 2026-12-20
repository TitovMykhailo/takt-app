package app.takt.logic

import app.takt.domain.model.TaktEvent
import kotlinx.datetime.LocalDate

/** What is going on now and what comes next, for the «Сейчас» card and the focus timer. */
object Now {
    /** The undone timed event of [today] that covers [minute]; the one ending first when several do. */
    fun current(events: List<TaktEvent>, today: LocalDate, minute: Int): TaktEvent? =
        events.filter { it.date == today && !it.done && it.startMinute != null && it.startMinute <= minute && minute < it.startMinute + it.durationMin }
            .minWithOrNull(compareBy({ it.startMinute!! + it.durationMin }, { it.title }))

    /** The next undone timed event of [today] starting within [withinMin] minutes after [minute]. */
    fun next(events: List<TaktEvent>, today: LocalDate, minute: Int, withinMin: Int = 120): TaktEvent? =
        events.filter { it.date == today && !it.done && it.startMinute != null && it.startMinute > minute && it.startMinute - minute <= withinMin }
            .minWithOrNull(compareBy({ it.startMinute!! }, { it.title }))

    /** Seconds left of [e] at [secondOfDay]; never below zero. */
    fun secondsLeft(e: TaktEvent, secondOfDay: Int): Int = maxOf(0, ((e.startMinute ?: 0) + e.durationMin) * 60 - secondOfDay)
}
