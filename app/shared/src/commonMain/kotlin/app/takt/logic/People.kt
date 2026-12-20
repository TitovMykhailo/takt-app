package app.takt.logic

import app.takt.domain.model.EventColor
import app.takt.domain.model.Person

object People {
    private val palette = listOf(EventColor.Sky, EventColor.Pink, EventColor.Lime, EventColor.Orange, EventColor.Aqua, EventColor.Yellow)

    fun colorFor(index: Int): EventColor = palette[index % palette.size]

    /** Case endings of Russian first names: Лиза → Лизы, Лизе, Лизу, Лизой; Иван → Ивана, Ивану, Иваном. */
    private val endings = setOf("", "а", "я", "ы", "и", "е", "у", "ю", "ой", "ей", "ою", "ею", "ом", "ем", "ь", "й")
    private const val SOFT = "аяоеёиыуюьй"

    /**
     * Friends named in a title in any case: «Обед с Лизой» finds Лиза, «кино с Мишей и Олей» finds Миша and Оля,
     * «лизинг» finds nobody. The stem is the name without a final vowel; what follows must be a case ending.
     */
    fun mentioned(title: String, people: List<Person>): List<Person> {
        val words = title.lowercase().replace('ё', 'е').split(Regex("[^\\p{L}]+")).filter { it.length >= 2 }
        return people.filter { p ->
            val first = p.name.trim().lowercase().replace('ё', 'е').split(Regex("\\s+")).firstOrNull().orEmpty()
            if (first.length < 3) return@filter false
            val stem = if (first.last() in SOFT) first.dropLast(1) else first
            words.any { w -> w.startsWith(stem) && w.removePrefix(stem) in endings }
        }
    }
}
