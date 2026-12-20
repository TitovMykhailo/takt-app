package app.takt.logic

import app.takt.domain.contracts.EditChange
import app.takt.domain.contracts.EditKind
import app.takt.domain.model.TaktEvent
import app.takt.domain.time.Days

/** What a spoken change does to an event; null means the event goes. Checked by ordinary code before saving. */
object EditApply {
    fun apply(e: TaktEvent, c: EditChange): TaktEvent? = when (c.kind) {
        EditKind.Delete -> null
        EditKind.Done -> e.copy(done = true)
        EditKind.Rename -> e.copy(title = c.title.trim().ifEmpty { e.title })
        EditKind.Move -> e.copy(date = c.date ?: e.date, startMinute = c.startMinute ?: e.startMinute)
        EditKind.Shift -> {
            val start = e.startMinute
            if (start == null) e
            else {
                // Across midnight the day changes with it.
                val total = start + c.shiftMin
                e.copy(date = Days.shift(e.date, total.floorDiv(1440)), startMinute = total.mod(1440))
            }
        }
    }
}
