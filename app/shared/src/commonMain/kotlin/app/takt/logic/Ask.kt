package app.takt.logic

import app.takt.domain.model.TaktEvent
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate

/**
 * Questions about the schedule, by voice or typed: «Когда я свободен в пятницу?», «Что у меня завтра?»
 * (Ukrainian and English too). They never change the calendar: the day opens with the answer on top.
 */
object Ask {
    enum class Kind { Free, Agenda }

    data class Question(val kind: Kind, val date: LocalDate)

    /** A free stretch of the day, minutes from midnight. */
    data class Window(val start: Int, val end: Int) {
        val minutes: Int get() = end - start
    }

    private val opts = setOf(RegexOption.IGNORE_CASE)
    private val freeRx = Regex(
        """когда\s+(?:я\s+)?(?:свобод|могу|можно)|есть\s+ли\s+(?:свободн\p{L}*\s+)?(?:окн|время)|""" +
            """коли\s+(?:я\s+)?(?:вільн|можу|можна)|чи\s+є\s+(?:вільн\p{L}*\s+)?(?:вікн|час)|""" +
            """when\s+am\s+i\s+free|am\s+i\s+free""",
        opts,
    )
    /** Words that may also be a plan («Свободное время с детьми в 18:00»): a question only with «?» or «покажи». */
    private val freeWeakRx = Regex("""свободн\p{L}*\s+(?:время|окн)|вільн\p{L}*\s+(?:час|вікн)|free\s+(?:time|slots?)""", opts)
    private val agendaRx = Regex(
        """что\s+у\s+меня|что\s+(?:запланировано|в\s+планах)|какие\s+у\s+меня\s+(?:дела|планы)|""" +
            """що\s+(?:у|в)\s+мене|що\s+заплановано|які\s+в?\s*мене\s+(?:справи|плани)|""" +
            """what\s+do\s+i\s+have|what'?s\s+on\s+(?:my|today|tomorrow|on)|what\s+are\s+my\s+plans""",
        opts,
    )
    private val askRx = Regex("""\?|^(?:покажи|подскажи|скажи|покажи-ка|покажи мне|show|tell)""", opts)

    private val weekdays = listOf(
        listOf("понедельник", "понеділ", "monday"),
        listOf("вторник", "вівтор", "tuesday"),
        listOf("сред", "серед", "wednesday"),
        listOf("четверг", "четвер", "thursday"),
        listOf("пятниц", "п'ятниц", "пʼятниц", "friday"),
        listOf("суббот", "субот", "saturday"),
        listOf("воскресень", "неділ", "sunday"),
    )

    /** The question in [phrase], or null when it is not one (then it is a plan as usual). */
    fun parse(phrase: String, today: LocalDate): Question? {
        val p = phrase.trim().lowercase()
        if (p.isEmpty()) return null
        val kind = when {
            freeRx.containsMatchIn(p) -> Kind.Free
            freeWeakRx.containsMatchIn(p) && askRx.containsMatchIn(p) -> Kind.Free
            agendaRx.containsMatchIn(p) -> Kind.Agenda
            else -> return null
        }
        return Question(kind, dateIn(p, today))
    }

    /** «сегодня / завтра / послезавтра», a weekday (the next one; today's name means today), else today. */
    internal fun dateIn(p: String, today: LocalDate): LocalDate {
        when {
            Regex("""послезавтра|післязавтра|day after tomorrow""").containsMatchIn(p) -> return Days.shift(today, 2)
            Regex("""завтра|tomorrow""").containsMatchIn(p) -> return Days.shift(today, 1)
        }
        weekdays.forEachIndexed { i, names ->
            if (names.any { p.contains(it) }) {
                val ahead = (i - today.dayOfWeek.ordinal + 7) % 7
                val nextWeek = Regex("""следующ|наступн|next""").containsMatchIn(p) && ahead == 0
                return Days.shift(today, if (nextWeek) 7 else ahead)
            }
        }
        return today
    }

    /**
     * Free windows of at least [minMinutes] on [date] between [dayStart] and [dayEnd], around timed events;
     * today they start from [nowMinute] (rounded up to a quarter).
     */
    fun free(
        events: List<TaktEvent>,
        date: LocalDate,
        nowMinute: Int?,
        dayStart: Int = 8 * 60,
        dayEnd: Int = 22 * 60,
        minMinutes: Int = 30,
    ): List<Window> {
        var from = dayStart
        if (nowMinute != null) from = maxOf(from, (nowMinute + 14) / 15 * 15)
        val busy = events.filter { it.date == date && it.startMinute != null }
            .map { it.startMinute!! to it.startMinute + it.durationMin }
            .sortedBy { it.first }
        val out = mutableListOf<Window>()
        var cursor = from
        for ((s, e) in busy) {
            if (s > cursor) out += Window(cursor, minOf(s, dayEnd))
            cursor = maxOf(cursor, e)
            if (cursor >= dayEnd) break
        }
        if (cursor < dayEnd) out += Window(cursor, dayEnd)
        return out.filter { it.minutes >= minMinutes }
    }
}
