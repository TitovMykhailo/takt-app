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
        var condition: EventDraft? = null
        var carriedSame = false
        for (piece in pieces.map { it.trim() }.filter { it.isNotEmpty() }) {
            val same = piece.startsWith(Flow.SAME)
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
            // «в 9 и в 14 созвон», «в понедельник и в среду в 19 английский»: the time said first, joined by «и», is the
            // same task at another time, not a correction of this one.
            val lead = carried
            if (lead != null && carriedSame && d.title.isNotEmpty() && anchored(d) && built.isNotEmpty()) {
                built[built.size - 1] = shareClock(built.last(), lead)
                built += again(built.last(), lead)
                carried = null
            }
            if (lead != null && carried != null && same && d.title.isNotEmpty() && anchored(d) && (lead.startMinute != null || lead.dayNamed)) {
                built += d.copy(
                    date = if (lead.dayNamed) lead.date else d.date,
                    startMinute = lead.startMinute ?: d.startMinute,
                    part = if (lead.startMinute != null) lead.part else d.part,
                    timeChoices = if (lead.startMinute != null) lead.timeChoices else d.timeChoices,
                    dayNamed = d.dayNamed || lead.dayNamed,
                )
                carried = null
            }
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
            carriedSame = false
            if (d.title.isEmpty() && d.durationNamed && d.startMinute == null && built.isNotEmpty()) {
                built[built.size - 1] = built.last().copy(durationMin = d.durationMin, durationNamed = true)
                continue
            }
            // «позвонить маме сегодня и завтра», «принять лекарство утром и вечером в восемь»: no action of its own after
            // «и» — the same task again at that time (and a clock said once serves both parts of the day).
            // Decided by what comes next: a task without a time of its own takes this time («…, and in the evening,
            // if there's time, the gym»); otherwise (another timed task, or nothing) it is the same action again.
            if (d.title.isEmpty() && same && built.isNotEmpty() && anchored(d)) { carried = d; carriedSame = true; continue }
            if (d.title.isEmpty()) { carried = d; continue }
            // «Если будет дождь, отменить пробежку»: the condition is not a task; it goes with the one after it.
            if (conditionRx.containsMatchIn(d.title)) { condition?.let { built += it }; condition = d; continue }
            condition?.let { c -> d = d.copy(condition = c.title); condition = null }
            if (built.none { it.title.equals(d.title, true) && it.date == d.date && it.startMinute == d.startMinute }) built += d
        }
        // «… сегодня и завтра» at the end: the same task again. «в 10» alone: an untitled task for the review to ask about.
        carried?.let { c ->
            if (carriedSame && built.isNotEmpty()) { built[built.size - 1] = shareClock(built.last(), c); built += again(built.last(), c) }
            else built += c
        }
        // A condition with nothing after it stays a task, so nothing said is lost.
        condition?.let { built += it }
        return built
    }

    private val conditionRx = Regex("""^(?:если|якщо|коли\s+буде|if|unless|in\s+case)(?![\p{L}])""", RegexOption.IGNORE_CASE)

    /** «Найди где свободно», «вставь куда-нибудь», «find a slot»: how to plan, not what to do. */
    val instructionRx = Regex("""^(?:найди|найти|подбери|поставь|вставь|впиши|знайди|постав|встав|find|fit\s+(?:it|them)|put\s+(?:it|them))(?:\s+(?:мне|мені|it|them|a|some))?\s+(?:где|куда|когда|де|куди|коли|where|when|wherever|whenever|time|slot|a\s+slot|free\s+time|свободн\p{L}*|вільн\p{L}*|время|час|окно|вікно|место|місце|куда-нибудь|куди-небудь|когда-нибудь)(?:\s+.*)?$""", RegexOption.IGNORE_CASE)

    /** «Не надо завтра к врачу», «no need to call»: a cancelled wish, not a new task. */
    val negationRx = Regex("""^(?:не\s+(?:надо|нужно|треба|потрібно|буду|будем)|no\s+need\s+to|don['’]?t\s+(?:need|have)\s+to|not\s+going\s+to)(?![\p{L}])""", RegexOption.IGNORE_CASE)

    private fun anchored(d: EventDraft): Boolean = d.startMinute != null || d.part != null || d.dayNamed || d.timeChoices.isNotEmpty()

    /** [prev] once more at the day and time of [at]; everything else (title, length, colour, flags) is the same. */
    private fun again(prev: EventDraft, at: EventDraft): EventDraft = prev.copy(
        date = if (at.dayNamed) at.date else prev.date,
        startMinute = at.startMinute ?: if (at.dayNamed) prev.startMinute.takeIf { prev.part == null } else prev.startMinute,
        part = if (at.part != null) at.part else if (at.startMinute != null) null else prev.part,
        timeChoices = at.timeChoices,
        dayNamed = prev.dayNamed || at.dayNamed,
    )

    /** «утром и вечером в восемь»: the clock said with the second part of the day is the clock of the first one too. */
    private fun shareClock(prev: EventDraft, at: EventDraft): EventDraft {
        val part = prev.part ?: return prev
        val clock = at.startMinute ?: return prev
        // With a part of the day the start is only its usual suggestion; a said clock wins.
        val base = clock % 720
        val minute = listOf(base, base + 720).firstOrNull { it >= part.from && it < part.to } ?: return prev
        return prev.copy(startMinute = minute, part = null, timeChoices = emptyList())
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
