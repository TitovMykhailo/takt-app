package app.takt

import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import app.takt.domain.model.TaktEvent
import app.takt.domain.time.FixedAppClock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/** The reference moment of the spec: 18.12.2026 in Europe/Berlin, default duration 30 minutes. */
object Fixtures {
    val berlin = TimeZone.of("Europe/Berlin")
    val today = LocalDate(2026, 12, 18)
    fun clock(hour: Int = 8, minute: Int = 0) = FixedAppClock(LocalDateTime(2026, 12, 18, hour, minute), berlin)

    private var n = 0
    fun id(): String = "id${++n}"

    fun event(
        title: String,
        start: Int?,
        dur: Int = 30,
        color: EventColor = EventColor.Gray,
        date: LocalDate = today,
        symbol: EventSymbol = EventSymbol.Calendar,
        done: Boolean = false,
        id: String = id(),
    ) = TaktEvent(id, title, date, start, dur, "Europe/Berlin", done, color, symbol)

    /** The prototype's demo day (master.md): six timed events and two flexible tasks. */
    fun demoDay(date: LocalDate = today) = listOf(
        event("Чтение", 540, 60, EventColor.Yellow, date, EventSymbol.Book),
        event("Зарядка", 615, 45, EventColor.Lime, date, EventSymbol.Sport),
        event("Планёрка", 690, 30, EventColor.Gray, date, EventSymbol.Screen, done = true),
        event("Обед с Лизой", 780, 60, EventColor.Sky, date, EventSymbol.Meal),
        event("Мой проект", 900, 90, EventColor.Pink, date, EventSymbol.Work),
        event("Йога", 1110, 60, EventColor.Gray, date, EventSymbol.Leaf),
        event("В аптеку", null, 20, EventColor.Gray, date, EventSymbol.Bag),
        event("За посылкой", null, 30, EventColor.Gray, date, EventSymbol.Bag),
    )
}
