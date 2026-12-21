package app.takt.logic

import app.takt.domain.contracts.InterpretRequest
import kotlinx.datetime.LocalDate

/**
 * Morning or evening for an hour said without «утра / вечера», «am / pm» (all three languages).
 * 1–5 are the afternoon (nobody calls at three at night), 9–11 the morning, and 6–8 are genuinely both: the words
 * of the task decide («ужин» → evening, «пробежка» → morning); when they do not, the app asks instead of guessing,
 * because a wrong guess can make the person miss something.
 */
object Halves {
    private val evening = Regex(
        """(?i)(ужин|вечер|вечір|вечір|кино|кіно|театр|концерт|бар(?![\p{L}])|паб|клуб|вечеринк|вечірк|свидан|побачен|спектакл|ресторан|футбол|матч|сериал|серіал|dinner|supper|movie|cinema|party|concert|theat|(?<![\p{L}])date(?![\p{L}])|drinks|pub(?![\p{L}])|bar(?![\p{L}])|show(?![\p{L}])|game(?![\p{L}])|match(?![\p{L}]))""",
    )
    private val morning = Regex(
        """(?i)(завтрак|снідан|пробежк|пробіжк|зарядк|утрен|ранков|будильник|подъ[её]м|разминк|садик|садочок|садочк|школ|лекци|лекці|планёрк|планерк|планірк|breakfast|(?<![\p{L}])run(?![\p{L}])|jog|commute|stand-?up|school|lecture)""",
    )

    /** A guess: the likelier minute, both choices when it is a real toss-up (morning first), and the other half. */
    class Guess(val start: Int, val choices: List<Int>, val other: Int?)

    fun guess(hour: Int, minute: Int, text: String): Guess {
        val am = hour * 60 + minute
        if (hour !in 1..11) return Guess(am, emptyList(), null)
        val eve = evening.containsMatchIn(text)
        val morn = morning.containsMatchIn(text)
        // «пів на шосту» (5:30) is as open as six or seven; 1–5 on the hour are the afternoon.
        val open = hour in 6..7 || (hour == 5 && minute >= 30)
        return when {
            hour <= 5 && !open -> Guess(am + 720, emptyList(), am)
            eve -> Guess(am + 720, emptyList(), am)
            morn -> Guess(am, emptyList(), am + 720)
            open -> Guess(am, listOf(am, am + 720), am + 720)
            hour <= 5 -> Guess(am + 720, emptyList(), am)
            else -> Guess(am, emptyList(), am + 720)
        }
    }

    /**
     * «Сегодня в 7 позвонить», «today at nine call the hotel» said at ten: the morning hour is gone, so the evening
     * is meant and nobody is asked.
     */
    fun settle(start: Int?, choices: List<Int>, other: Int?, date: LocalDate, r: InterpretRequest): Pair<Int?, List<Int>> {
        val now = r.nowMinute
        if (start != null && date == r.today && now != null && start < now && other != null && other > now) return other to emptyList()
        return start to choices
    }
}
