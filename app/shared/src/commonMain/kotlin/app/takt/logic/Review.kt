package app.takt.logic

import app.takt.domain.model.CalendarData
import app.takt.domain.model.Meeting
import app.takt.domain.model.TaktEvent
import kotlinx.datetime.LocalDate

/**
 * «Неделя одним взглядом»: what the week (or month) held, gathered on the device — meetings and their decisions,
 * tasks still open, the biggest things done, the journal. An AI, when there is one, turns it into a few sentences.
 */
object Review {
    data class Decision(val text: String, val meeting: String, val eventId: String)

    data class Period(
        val start: LocalDate,
        val end: LocalDate,
        val meetings: Int,
        val meetingSeconds: Int,
        val decisions: List<Decision>,
        val openTasks: List<Decision>,
        /** Done events, longest first (the biggest things of the period). */
        val done: List<TaktEvent>,
        val notes: Int,
    ) {
        val isEmpty: Boolean get() = meetings == 0 && done.isEmpty() && notes == 0
    }

    fun build(data: CalendarData, start: LocalDate, end: LocalDate): Period {
        val events = data.events.associateBy { it.id }
        val meetings = data.meetings
            .mapNotNull { mt -> events[mt.eventId]?.takeIf { it.date in start..end }?.let { mt to it } }
            .filter { (mt, _) -> mt.pieces.isNotEmpty() }
            .sortedWith(compareBy({ it.second.date }, { it.second.startMinute ?: 0 }))
        fun title(e: TaktEvent) = e.title.ifBlank { app.takt.domain.text.tr("Встреча") }
        // One or two decisions from each meeting, so a long meeting does not take the whole card.
        val decisions = meetings.flatMap { (mt, e) -> mt.summary?.takeaways.orEmpty().take(2).map { Decision(it, title(e), e.id) } }
        val open = meetings.flatMap { (mt, e) -> mt.openActions.map { Decision(it, title(e), e.id) } }
        val meetingIds = meetings.map { it.second.id }.toSet()
        val done = data.events.filter { it.date in start..end && it.done && it.id !in meetingIds }
            .sortedWith(compareByDescending<TaktEvent> { it.durationMin }.thenBy { it.date })
        val notes = data.pages.count { it.date in start..end && it.text.isNotBlank() }
        return Period(start, end, meetings.size, meetings.sumOf { it.first.seconds }, decisions, open, done, notes)
    }

    /** What goes to the AI: only the gathered lines, never whole transcripts. */
    fun text(p: Period, data: CalendarData): String = buildString {
        appendLine("Period: ${p.start} — ${p.end}")
        if (p.decisions.isNotEmpty()) { appendLine("Decisions at meetings:"); p.decisions.forEach { appendLine("- ${it.text} (${it.meeting})") } }
        if (p.openTasks.isNotEmpty()) { appendLine("Open tasks:"); p.openTasks.take(10).forEach { appendLine("- ${it.text}") } }
        if (p.done.isNotEmpty()) { appendLine("Done:"); p.done.take(12).forEach { appendLine("- ${it.title}") } }
        val notes = data.pages.filter { it.date in p.start..p.end && it.text.isNotBlank() }.joinToString("\n") { it.text.take(300) }
        if (notes.isNotBlank()) { appendLine("Journal:"); appendLine(notes.take(1500)) }
    }

    fun prompt(lang: String): String =
        "You write a short look back at a person's week from their calendar, meetings and journal. " +
            "Two or three warm, plain sentences: what mattered, what was done, what is still open. No lists, no advice, " +
            "nothing invented. Reply with one JSON object only: {\"text\":\"...\"}. " + Meetings.native(lang)

    fun decode(raw: String): String? = runCatching {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(CloudModel.extractJson(raw) ?: raw) as kotlinx.serialization.json.JsonObject
        (o["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content
    }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.take(600)
}
