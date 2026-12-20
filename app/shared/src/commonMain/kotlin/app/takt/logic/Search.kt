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

    fun run(data: CalendarData, query: String, today: LocalDate, limit: Int = 60): Result {
        val w = words(query)
        if (w.isEmpty()) return Result(emptyList(), emptyList())
        fun hit(text: String) = norm(text).let { t -> w.all { it in t } }
        val events = data.events.filter { hit(it.title + " " + it.note) }
        // Coming events first (nearest on top), then the past (latest on top).
        val (ahead, past) = events.partition { it.date >= today }
        val sorted = ahead.sortedWith(compareBy({ it.date }, { it.startMinute ?: 1500 })) +
            past.sortedWith(compareByDescending<TaktEvent> { it.date }.thenBy { it.startMinute ?: 1500 })
        val pages = data.pages.filter { hit(it.text) }.sortedByDescending { it.date }
        val meetings = data.meetings.mapNotNull { mt -> meetingHit(mt, data.events.firstOrNull { it.id == mt.eventId }, w) }
            .sortedByDescending { it.event?.date }
        return Result(sorted.take(limit), pages.take(limit), meetings.take(limit))
    }

    private fun meetingHit(mt: Meeting, e: TaktEvent?, w: List<String>): MeetingHit? {
        val s = mt.summary
        val notes = listOfNotNull(s?.summary, mt.handNotes).plus(s?.takeaways.orEmpty()).plus(s?.actions.orEmpty())
        val all = norm((e?.title ?: "") + " " + mt.text + " " + notes.joinToString(" "))
        if (w.isEmpty() || !w.all { it in all }) return null
        // Where it was said: the piece with most of the words, the earliest among equals.
        val piece = mt.pieces.map { p -> p to w.count { it in norm(p.text) } }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        val note = notes.firstOrNull { n -> w.any { it in norm(n) } }
        return when {
            piece != null && (note == null || w.count { it in norm(piece.text) } >= w.count { it in norm(note) }) -> MeetingHit(mt, e, piece.at, piece.text)
            note != null -> MeetingHit(mt, e, null, note)
            else -> MeetingHit(mt, e, null, s?.summary?.ifBlank { null } ?: mt.text)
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
