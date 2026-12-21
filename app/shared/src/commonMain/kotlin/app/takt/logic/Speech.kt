package app.takt.logic

import app.takt.domain.contracts.EventDraft

/**
 * What the Russian and English rules share once a phrase is cut into pieces: a self-correction («нет, в 11»,
 * «no wait, tonight») replaces what it names in the task before it; a piece with only a time or a condition goes
 * to the task after it; a piece with only a length («это на час», «it'll take an hour») goes to the task before it;
 * the same task said twice is kept once. Nothing said is dropped without a reason.
 */
object Speech {
    fun assemble(
        pieces: List<String>,
        mark: String,
        build: (String) -> EventDraft,
        startsWithVerb: (String) -> Boolean,
        namesDay: (String) -> Boolean,
        prepareFix: (String) -> String = { it },
        day: (() -> kotlinx.datetime.LocalDate)? = null,
        setDay: ((kotlinx.datetime.LocalDate) -> Unit)? = null,
    ): List<EventDraft> {
        val built = mutableListOf<EventDraft>()
        var carried: EventDraft? = null
        for (piece in pieces.map { it.trim() }.filter { it.isNotEmpty() }) {
            val parts = piece.split(mark)
            var d = build(parts[0])
            val kept = day?.invoke()
            for (raw in parts.drop(1).filter { it.isNotBlank() }) {
                val fix = prepareFix(raw)
                val c = build(fix)
                d = corrected(d, c, namesDay(fix), startsWithVerb)
            }
            // «Завтра позвонить маме, хотя нет, сегодня, …» moves the whole talk to today; «…, купить продукты, хотя нет,
            // в пятницу» moves only the groceries: the day was not said in that task, so the next ones keep theirs.
            if (kept != null && !namesDay(parts[0])) setDay?.invoke(kept)
            carried?.let { p ->
                val keep = d.startMinute != null
                d = d.copy(
                    startMinute = d.startMinute ?: p.startMinute,
                    part = if (keep) d.part else p.part,
                    timeChoices = if (keep) d.timeChoices else p.timeChoices,
                    optional = d.optional || p.optional,
                    important = d.important || p.important,
                )
            }
            carried = null
            if (d.title.isEmpty() && d.durationNamed && d.startMinute == null && built.isNotEmpty()) {
                built[built.size - 1] = built.last().copy(durationMin = d.durationMin, durationNamed = true)
                continue
            }
            if (d.title.isEmpty()) { carried = d; continue }
            if (built.none { it.title.equals(d.title, true) && it.date == d.date && it.startMinute == d.startMinute }) built += d
        }
        // «в 10» alone: an untitled task for the review screen to ask about.
        carried?.let { built += it }
        return built
    }

    private fun corrected(d: EventDraft, c: EventDraft, dayNamed: Boolean, startsWithVerb: (String) -> Boolean): EventDraft {
        val words = { t: String -> t.split(' ').count { it.isNotBlank() } }
        val title = when {
            c.title.isEmpty() -> d.title
            // «Купить хлеб, точнее батон», «Buy bread, I mean a baguette»: the verb stays, the thing changes.
            startsWithVerb(d.title) && !startsWithVerb(c.title) -> d.title.substringBefore(' ') + " " + c.title.replaceFirstChar { it.lowercase() }
            words(c.title) == 1 && words(d.title) > 1 -> d.title.substringBeforeLast(' ') + " " + c.title.replaceFirstChar { it.lowercase() }
            else -> c.title
        }
        // «Yoga at 7 pm, actually 8»: the evening stays the evening.
        val pm = c.startMinute?.let { s -> (d.startMinute ?: 0) >= 720 && s in 360 until 720 && (d.startMinute ?: 0) - s > 360 } == true
        val start = c.startMinute?.let { s -> if (pm) s + 720 else s } ?: d.startMinute
        return d.copy(
            title = title,
            date = if (dayNamed) c.date else d.date,
            startMinute = start,
            part = if (c.startMinute != null) c.part else d.part,
            timeChoices = if (c.startMinute == null) d.timeChoices else if (pm) emptyList() else c.timeChoices,
            durationMin = if (c.durationNamed) c.durationMin else d.durationMin,
            durationNamed = d.durationNamed || c.durationNamed,
            dayNamed = d.dayNamed || dayNamed,
            symbol = if (c.title.isEmpty()) d.symbol else c.symbol,
            important = d.important || c.important,
            optional = d.optional || c.optional,
            after = d.after || c.after,
            deadline = c.deadline ?: d.deadline,
            deadlineMinute = c.deadlineMinute ?: d.deadlineMinute,
        )
    }
}
