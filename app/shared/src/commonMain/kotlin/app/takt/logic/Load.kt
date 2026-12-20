package app.takt.logic

import app.takt.domain.text.tr

import app.takt.domain.model.EventColor
import app.takt.domain.model.TaktEvent
import kotlinx.datetime.LocalDate

/**
 * How full a day is: minutes of planned time (an event without time counts as its duration too) → level 0..4.
 * The calendar paints levels from calm green to busy pink, so heavy days stand out at a glance.
 */
object Load {
    /** Upper bounds in minutes of levels 1..3; above the last is level 4. */
    private val bounds = listOf(120, 240, 360)

    val colors = listOf(EventColor.Lime, EventColor.Yellow, EventColor.Orange, EventColor.Pink)
    val labels: List<String> get() = listOf(tr("Свободно"), tr("Немного"), tr("Средне"), tr("Плотно"), tr("Очень плотно"))

    fun minutes(events: List<TaktEvent>): Map<LocalDate, Int> =
        events.groupBy { it.date }.mapValues { (_, list) -> list.sumOf { it.durationMin } }

    fun level(minutes: Int): Int = when {
        minutes <= 0 -> 0
        minutes <= bounds[0] -> 1
        minutes <= bounds[1] -> 2
        minutes <= bounds[2] -> 3
        else -> 4
    }

    /** null for a free day. */
    fun color(level: Int): EventColor? = if (level == 0) null else colors[level - 1]
}
