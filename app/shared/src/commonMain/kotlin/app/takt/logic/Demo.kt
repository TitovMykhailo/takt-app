package app.takt.logic

import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import app.takt.domain.model.TaktEvent
import kotlinx.datetime.LocalDate

/**
 * The prototype's demo day (master.md). Used only in tests, screenshots and the explicit demo mode
 * (`--demo` on desktop, `?demo` on the web); a normal first launch starts with an empty calendar.
 */
object Demo {
    /** Titles in Russian, Ukrainian and English, in the order of [day]; the last item is the note of the project. */
    private val titles = mapOf(
        "ru" to listOf("Чтение", "Зарядка", "Планёрка", "Обед с Лизой", "Мой проект", "Йога", "В аптеку", "За посылкой",
            "Собрать макет экрана статистики и показать команде."),
        "uk" to listOf("Читання", "Зарядка", "Планування", "Обід з Лізою", "Мій проєкт", "Йога", "В аптеку", "По посилку",
            "Зібрати макет екрана статистики й показати команді."),
        "en" to listOf("Reading", "Workout", "Stand-up", "Lunch with Liz", "My project", "Yoga", "Pharmacy", "Pick up a parcel",
            "Build the stats screen mock-up and show it to the team."),
    )

    /** [lang] is the interface language («ru», «uk», «en»), so App Store screenshots read naturally in each. */
    fun day(date: LocalDate, zone: String, newId: () -> String, lang: String = "ru"): List<TaktEvent> {
        val t = titles[lang] ?: titles.getValue("ru")
        fun e(title: String, start: Int?, dur: Int, color: EventColor, symbol: EventSymbol, done: Boolean = false, note: String = "") =
            TaktEvent(newId(), title, date, start, dur, zone, done, color, symbol, note)
        return listOf(
            e(t[0], 540, 60, EventColor.Yellow, EventSymbol.Book),
            e(t[1], 615, 45, EventColor.Lime, EventSymbol.Sport),
            e(t[2], 690, 30, EventColor.Gray, EventSymbol.Screen, done = true),
            e(t[3], 780, 60, EventColor.Sky, EventSymbol.Meal),
            e(t[4], 900, 90, EventColor.Pink, EventSymbol.Work, note = t[8]),
            e(t[5], 1110, 60, EventColor.Gray, EventSymbol.Leaf),
            e(t[6], null, 20, EventColor.Gray, EventSymbol.Bag),
            e(t[7], null, 30, EventColor.Gray, EventSymbol.Bag),
        )
    }
}
