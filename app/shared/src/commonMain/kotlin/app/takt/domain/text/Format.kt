package app.takt.domain.text

import app.takt.domain.model.TaktEvent
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month

/**
 * Formatting of dates, times, durations and counts (24-hour clock, Monday-first weeks). Russian by default;
 * English when [Lang] says so. The name stays for history: most of the app says Ru.dayMonth(…).
 */
object Ru {
    private val enMonths = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
    private val enWeekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    private val ukGenitive = listOf("січня", "лютого", "березня", "квітня", "травня", "червня", "липня", "серпня", "вересня", "жовтня", "листопада", "грудня")
    private val ukNominative = listOf("січень", "лютий", "березень", "квітень", "травень", "червень", "липень", "серпень", "вересень", "жовтень", "листопад", "грудень")
    private val ukWeekdays = listOf("понеділок", "вівторок", "середа", "четвер", "пʼятниця", "субота", "неділя")

    private val monthsGenitive = listOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря",
    )
    private val monthsNominative = listOf(
        "январь", "февраль", "март", "апрель", "май", "июнь",
        "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь",
    )
    private val weekdays = listOf("понедельник", "вторник", "среда", "четверг", "пятница", "суббота", "воскресенье")

    fun pad2(n: Int): String = if (n < 10) "0$n" else n.toString()

    /** «18 декабря». */
    fun dayMonth(d: LocalDate): String = when {
        Lang.en -> "${enMonths[d.month.ordinal]} ${d.day}"
        Lang.uk -> "${d.day} ${ukGenitive[d.month.ordinal]}"
        else -> "${d.day} ${monthsGenitive[d.month.ordinal]}"
    }

    /** «18.12.2026». */
    fun numeric(d: LocalDate): String = "${pad2(d.day)}.${pad2(d.month.ordinal + 1)}.${d.year}"

    /** «Пятница». */
    fun weekday(d: LocalDate): String = weekdayOf(d.dayOfWeek).replaceFirstChar { it.uppercase() }
    fun weekdayOf(d: DayOfWeek): String = when {
        Lang.en -> enWeekdays[d.ordinal]
        Lang.uk -> ukWeekdays[d.ordinal]
        else -> weekdays[d.ordinal]
    }

    /** «Декабрь 2026». */
    fun monthYear(d: LocalDate): String = monthName(d.month).replaceFirstChar { it.uppercase() } + " " + d.year
    fun monthName(m: Month): String = when {
        Lang.en -> enMonths[m.ordinal]
        Lang.uk -> ukNominative[m.ordinal]
        else -> monthsNominative[m.ordinal]
    }

    /** «19:05»; 1440 is shown as «24:00» only as an end. */
    fun time(minute: Int): String = pad2(minute / 60) + ":" + pad2(minute % 60)

    /** «09:00–10:00» or «Без времени». */
    fun range(e: TaktEvent): String = range(e.startMinute, e.durationMin)
    fun range(start: Int?, duration: Int): String =
        if (start == null) tr("Без времени") else time(start) + "–" + time(start + duration)

    /** «1 ч 30 мин», «45 мин». */
    fun duration(min: Int): String =
        if (Lang.en) (if (min >= 60) "${min / 60} h" + (if (min % 60 != 0) " ${min % 60} min" else "") else "$min min")
        else if (Lang.uk) (if (min >= 60) "${min / 60} год" + (if (min % 60 != 0) " ${min % 60} хв" else "") else "$min хв")
        else if (min >= 60) "${min / 60} ч" + (if (min % 60 != 0) " ${min % 60} мин" else "") else "$min мин"

    /** Russian plural: plural(2) → «2 события». */
    fun plural(n: Int, forms: List<String> = TASKS): String {
        if (Lang.en) {
            val (one, many) = enForms[forms[0]] ?: (tr(forms[0]) to tr(forms[2]))
            return "$n " + if (n == 1) one else many
        }
        // Ukrainian counts like Russian (1 / 2–4 / 5+), with its own words.
        val f = if (Lang.uk) ukForms[forms[0]] ?: forms.map { tr(it) } else forms
        val m100 = n % 100
        val m10 = n % 10
        val form = when {
            m100 in 11..14 -> f[2]
            m10 == 1 -> f[0]
            m10 in 2..4 -> f[1]
            else -> f[2]
        }
        return "$n $form"
    }

    private val ukForms = mapOf(
        "фрагмент" to listOf("фрагмент", "фрагменти", "фрагментів"),
        "событие" to listOf("подія", "події", "подій"), "дело" to listOf("справа", "справи", "справ"),
        "наклейка" to listOf("наліпка", "наліпки", "наліпок"), "день" to listOf("день", "дні", "днів"),
        "человек" to listOf("людина", "людини", "людей"), "фото" to listOf("фото", "фото", "фото"),
        "минута" to listOf("хвилина", "хвилини", "хвилин"), "час" to listOf("година", "години", "годин"),
        "файл" to listOf("файл", "файли", "файлів"),
        "запись" to listOf("запис", "записи", "записів"), "задача" to listOf("завдання", "завдання", "завдань"),
        "встреча" to listOf("зустріч", "зустрічі", "зустрічей"), "заметка" to listOf("нотатка", "нотатки", "нотаток"),
    )

    private val enForms = mapOf(
        "фрагмент" to ("part" to "parts"),
        "событие" to ("event" to "events"), "дело" to ("task" to "tasks"), "наклейка" to ("sticker" to "stickers"),
        "день" to ("day" to "days"), "человек" to ("person" to "people"), "фото" to ("photo" to "photos"),
        "минута" to ("minute" to "minutes"), "час" to ("hour" to "hours"), "файл" to ("file" to "files"),
        "запись" to ("recording" to "recordings"), "задача" to ("task" to "tasks"),
        "встреча" to ("meeting" to "meetings"), "заметка" to ("note" to "notes"),
    )

    val EVENTS = listOf("событие", "события", "событий")
    val TASKS = listOf("дело", "дела", "дел")
    val STICKERS = listOf("наклейка", "наклейки", "наклеек")
    val DAYS = listOf("день", "дня", "дней")
    val PIECES = listOf("фрагмент", "фрагмента", "фрагментов")
    val RECORDINGS = listOf("запись", "записи", "записей")
    val ACTIONS = listOf("задача", "задачи", "задач")
    val MEETINGS = listOf("встреча", "встречи", "встреч")
    /** Days with something written in the journal. */
    val NOTES = listOf("заметка", "заметки", "заметок")

    /** «18.12.2026» or «18.12» → date; null when impossible. */
    fun parseDate(text: String, fallbackYear: Int): LocalDate? {
        val m = Regex("""^\s*(\d{1,2})\.(\d{1,2})(?:\.(\d{4}))?\s*$""").find(text) ?: return null
        val (d, mo, y) = m.destructured
        return runCatching { LocalDate(y.ifEmpty { fallbackYear.toString() }.toInt(), mo.toInt(), d.toInt()) }.getOrNull()
    }

    /** «9:05», «09:05», «905» → minutes; null when not a time of day. */
    fun parseTime(text: String): Int? {
        val t = text.trim()
        if (t.isEmpty()) return null
        // «8:00», «8.00», «8-00», «8 00», «800», «0800», «8»: what people type into a time field.
        val m = Regex("""^(\d{1,2})\s*[:.\-–h ]\s*(\d{2})$""").find(t) ?: Regex("""^(\d{1,2})(\d{2})$""").find(t)
            ?: Regex("""^(\d{1,2})$""").find(t) ?: return null
        val h = m.groupValues[1].toInt()
        val mm = m.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() }?.toInt() ?: 0
        return if (h in 0..23 && mm in 0..59) h * 60 + mm else null
    }

    fun capitalize(s: String): String = s.replaceFirstChar { it.uppercase() }
}
