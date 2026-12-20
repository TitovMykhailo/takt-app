package app.takt.logic

import app.takt.domain.model.CalendarData
import app.takt.domain.model.DayPage
import app.takt.domain.model.Meeting
import app.takt.domain.model.TaktEvent
import kotlinx.datetime.LocalDate

/**
 * Search over event titles and notes, journal pages and recorded meetings (what was said, the takeaways and
 * handwritten notes); every word of the query must be found, case and «ё» aside.
 */
object Search {
    /** A meeting found by its words: [at] is the second of the recording where they were said, null when found in the notes. */
    data class MeetingHit(val meeting: Meeting, val event: TaktEvent?, val at: Int?, val text: String)

    data class Result(val events: List<TaktEvent>, val pages: List<DayPage>, val meetings: List<MeetingHit> = emptyList()) {
        val isEmpty: Boolean get() = events.isEmpty() && pages.isEmpty() && meetings.isEmpty()
        val size: Int get() = events.size + pages.size + meetings.size
    }

    private fun norm(s: String) = s.lowercase().replace('ё', 'е').replace('ʼ', '\'').replace('’', '\'')

    fun words(query: String): List<String> = norm(query).split(Regex("""[\s,.;:!?«»"()]+""")).filter { it.length >= 2 || it.any(Char::isDigit) }

    /**
     * Everything searchable, lower-cased once: built when the calendar changes (off the main thread), so each
     * typed letter only looks for words in ready text.
     */
    class Index(data: CalendarData) {
        internal val events = data.events.map { it to norm(it.title + " " + it.note) }
        internal val pages = data.pages.map { it to norm(it.text) }
        internal val meetings = data.meetings.map { mt ->
            val e = data.events.firstOrNull { it.id == mt.eventId }
            val s = mt.summary
            val notes = listOfNotNull(s?.summary, mt.handNotes).plus(s?.takeaways.orEmpty()).plus(s?.actions.orEmpty())
            MeetingDoc(mt, e, norm((e?.title ?: "") + " " + mt.text + " " + notes.joinToString(" ")), mt.pieces.map { it to norm(it.text) }, notes.map { it to norm(it) })
        }
    }

    internal class MeetingDoc(
        val meeting: Meeting, val event: TaktEvent?, val all: String,
        val pieces: List<Pair<app.takt.domain.model.MeetingPiece, String>>, val notes: List<Pair<String, String>>,
    )

    fun run(data: CalendarData, query: String, today: LocalDate, limit: Int = 60): Result = run(Index(data), query, today, limit)

    fun run(index: Index, query: String, today: LocalDate, limit: Int = 60): Result {
        val w = words(query)
        if (w.isEmpty()) return Result(emptyList(), emptyList())
        fun hit(t: String) = w.all { it in t }
        val events = index.events.filter { hit(it.second) }.map { it.first }
        // Coming events first (nearest on top), then the past (latest on top).
        val (ahead, past) = events.partition { it.date >= today }
        val sorted = ahead.sortedWith(compareBy({ it.date }, { it.startMinute ?: 1500 })) +
            past.sortedWith(compareByDescending<TaktEvent> { it.date }.thenBy { it.startMinute ?: 1500 })
        val pages = index.pages.filter { hit(it.second) }.map { it.first }.sortedByDescending { it.date }
        val meetings = index.meetings.filter { hit(it.all) }.map { meetingHit(it, w) }.sortedByDescending { it.event?.date }
        return Result(sorted.take(limit), pages.take(limit), meetings.take(limit))
    }

    private fun meetingHit(d: MeetingDoc, w: List<String>): MeetingHit {
        // Where it was said: the piece with most of the words, the earliest among equals.
        val piece = d.pieces.map { (p, t) -> p to w.count { it in t } }.filter { it.second > 0 }.maxByOrNull { it.second }
        val note = d.notes.map { (n, t) -> n to w.count { it in t } }.firstOrNull { it.second > 0 }
        return when {
            piece != null && (note == null || piece.second >= note.second) -> MeetingHit(d.meeting, d.event, piece.first.at, piece.first.text)
            note != null -> MeetingHit(d.meeting, d.event, null, note.first)
            else -> MeetingHit(d.meeting, d.event, null, d.meeting.summary?.summary?.ifBlank { null } ?: d.meeting.text)
        }
    }

    /** A piece of [text] around the first word found, for a result row. */
    fun snippet(text: String, query: String, around: Int = 40): String {
        val t = text.replace(Regex("""\s+"""), " ").trim()
        val first = words(query).map { norm(t).indexOf(it) }.filter { it >= 0 }.minOrNull() ?: return t.take(around * 2)
        val from = (first - around).coerceAtLeast(0)
        val to = (first + around).coerceAtMost(t.length)
        return (if (from > 0) "…" else "") + t.substring(from, to).trim() + (if (to < t.length) "…" else "")
    }
}
