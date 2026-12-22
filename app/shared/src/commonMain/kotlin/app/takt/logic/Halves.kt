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
        """(?i)(завтрак|снідан|пробежк|пробіжк|зарядк|утрен|ранков|будильник|подъ[её]м|разминк|садик|садочок|садочк|школ|лекци|лекці|планёрк|планерк|планірк|стендап|стенд-ап|breakfast|(?<![\p{L}])run(?![\p{L}])|jog|commute|stand-?up|school|lecture)""",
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
            // Words of the morning: the evening is not a reading of it, even when the morning has passed.
            morn -> Guess(am, emptyList(), null)
            open -> Guess(am, listOf(am, am + 720), am + 720)
            hour <= 5 -> Guess(am + 720, emptyList(), am)
            else -> Guess(am, emptyList(), am + 720)
        }
    }

    /**
     * A time said for today that has already passed is never moved silently (iteration 4: «standup at 9:30» said at
     * 10:20 became 21:30). It stays as said, and the other half of the day comes along as a choice only when it is a
     * real reading (no morning words, and it is still ahead); the review asks «уже прошло — когда?».
     */
    fun settle(start: Int?, choices: List<Int>, other: Int?, date: LocalDate, r: InterpretRequest, repeating: Boolean = false): Pair<Int?, List<Int>> {
        val now = r.nowMinute
        // A repeating task is about every such day, not about the hour that has just gone by today.
        if (repeating) return start to choices
        if (start != null && date == r.today && now != null && start < now) {
            val later = (choices + listOfNotNull(other)).filter { it > now && it != start }.minOrNull()
            return start to (if (later != null) listOf(start, later) else emptyList())
        }
        return start to choices
    }

    /** Whether [minute] on [date] is already behind [now] (the review asks instead of guessing). */
    fun passed(minute: Int?, date: LocalDate, today: LocalDate, now: Int?): Boolean = minute != null && now != null && date == today && minute < now
}
