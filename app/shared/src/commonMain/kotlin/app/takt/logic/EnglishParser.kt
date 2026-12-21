package app.takt.logic

import app.takt.domain.contracts.EditChange
import app.takt.domain.contracts.EditKind
import app.takt.domain.contracts.EventDraft
import app.takt.domain.contracts.EventSummary
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.contracts.InterpretResult
import app.takt.domain.contracts.RecolorChange
import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import app.takt.domain.model.Repeat
import app.takt.domain.model.RepeatKind
import app.takt.domain.text.tr
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate

/**
 * Rules for English phrases, the counterpart of [CommandParser]: «Tomorrow at 9 am workout»,
 * «Lunch at 13:00 for an hour, make it yellow and at 5 pm pick up the order», «Make yoga pink».
 * Like the Russian rules it never guesses wildly: what it does not understand stays in the title for the review.
 */
object EnglishParser {
    private val opts = setOf(RegexOption.IGNORE_CASE)
    private const val B = """(?<![\p{L}\p{N}])"""
    private const val E = """(?![\p{L}\p{N}])"""

    private val numberWords = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
    )
    private val spoken = numberWords.reversed().joinToString("|") + "|an|a"

    private const val WEEKDAYS = "monday|tuesday|wednesday|thursday|friday|saturday|sunday"
    private val months = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
    private val monthRx = months.joinToString("|") { it.take(3) + "(?:" + it.drop(3) + ")?" }

    private const val EN_DAY = """(?:mon|tues?|wed(?:nes)?|thu(?:rs?)?|fri|sat(?:ur)?|sun)(?:day)?s?"""
    private const val EN_PLURAL = """(?:mon|tues|wednes|thurs|fri|satur|sun)days"""
    private val enDayRx = Regex(EN_DAY, opts)

    /** «every day», «on weekdays», «on weekends», «every Tuesday», «on Tuesdays and Thursdays», «every week», «monthly». */
    private val repeatRx = Regex(
        B + """(?:(every\s+day|daily)|((?:on\s+)?weekdays|every\s+weekday)|((?:on\s+)?weekends|every\s+weekend)|((?:every\s+$EN_DAY|on\s+$EN_PLURAL)(?:\s*(?:,|and)\s*$EN_DAY)*)|(every\s+week|weekly)|(every\s+month|monthly))""" + E,
        opts,
    )

    private fun repeatOf(m: MatchResult): Repeat {
        val g = m.groupValues
        return when {
            g[1].isNotEmpty() -> Repeat(RepeatKind.Daily)
            g[2].isNotEmpty() -> Repeat(RepeatKind.Weekdays)
            g[3].isNotEmpty() -> Repeat(RepeatKind.Weekly, listOf(6, 7))
            g[4].isNotEmpty() -> Repeat(RepeatKind.Weekly, enDayRx.findAll(g[4].substringAfter(' ')).map { t ->
                listOf("mo", "tu", "we", "th", "fr", "sa", "su").indexOf(t.value.lowercase().take(2)) + 1
            }.filter { it > 0 }.distinct().sorted().toList())
            g[5].isNotEmpty() -> Repeat(RepeatKind.Weekly)
            else -> Repeat(RepeatKind.Monthly)
        }
    }

    private val dayRx = Regex(
        B + """(?:(day after tomorrow)|(today|tonight)|(tomorrow)|(?:on\s+|next\s+|this\s+)?($WEEKDAYS)|in\s+(\d+|$spoken)\s+days?|""" +
            """(?:on\s+)?(?:($monthRx)\s+(\d{1,2})(?:st|nd|rd|th)?|(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?($monthRx)))""" + E,
        opts,
    )
    private val clockRx = Regex(
        B + """(?:(?:at\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)|at\s+(\d{1,2}|${numberWords.reversed().joinToString("|")})(?::(\d{2}))?|(\d{1,2}):(\d{2})|(?:at\s+)?(noon|midday|midnight))""" +
            """(?:\s+(in the morning|in the afternoon|in the evening|at night|tonight))?""" + E,
        opts,
    )
    private val partOfDayRx = Regex(B + """(in the morning|in the afternoon|in the evening|at night|tonight|morning|afternoon|evening)""" + E, opts)
    private val amount = """(\d+(?:[.,]\d+)?|$spoken)\s*"""
    private val durationRx = Regex(
        B + """(?:for\s+)?(?:(half an hour|an hour and a half|one and a half hours?)|$amount(?:hours?|hrs?|h)(?:\s+(?:and\s+)?(\d+)\s*(?:minutes?|mins?|min))?|$amount(?:minutes?|mins?|min))""" + E,
        opts,
    )
    private val colorWords = "light blue|sky blue|blue|green|lime|yellow|pink|orange|turquoise|teal|aqua|gr[ae]y|no colou?r"
    private val colorRx = Regex(
        B + """(?:,?\s*(?:make it|colou?r it|paint it|highlight(?: it)?(?: in)?|mark(?: it)?(?: in)?)\s+)($colorWords)(?:\s+colou?r)?""" + E,
        opts,
    )
    /** «… in pink» only at the end of a part, so «walk in green park» keeps its words. */
    private val inColorRx = Regex(B + """,?\s*in\s+($colorWords)(?:\s+colou?r)?(?=\s*$)""", opts)
    private val recolorRx = Regex(
        """^(?:make|colou?r|paint|recolou?r|turn|change the colou?r of|change colou?r of)\s+(.+?)\s+(?:to\s+|into\s+|in\s+)?($colorWords)(?:\s+colou?r)?[.!]?$""",
        opts,
    )
    private val splitRx = Regex(
        """[;\n!?]+|\.(?!\d)|,?\s+(?:and|then|also)\s+(?=at\s|on\s|in\s|tomorrow|today|tonight|\d)|,\s*(?=at\s+\d|tomorrow|today|tonight)""",
        opts,
    )
    /** A chunk after a comma that only adds to the one before: a colour, a length, «make it…». */
    private val addOnRx = Regex("""^(?:make it|colou?r it|paint it|highlight|mark it|in\s+(?:$colorWords)|for\s+(?:\d|an?\s|half|one|two|three)|lasting)\b""", opts)
    private val verbs = "call|buy|go|pick up|pick|send|write|finish|clean|pay|book|email|text|meet|visit|take|get|do|read|cook|walk|wash|fix|order|check|prepare|plan|study|learn|practice|practise|work on|reply|answer|ask|bring|return|drop off|grab|make|see|watch|feed|water"
    private val andVerbRx = Regex(""",?\s+(?:and|then)\s+(?=(?:$verbs)\b)""", opts)
    private val numberComma = Regex("""(\d),(\d)""")

    /** «Dentist tomorrow at 10, buy bread and call mum» → three pieces; colours and lengths stay with their task. */
    private fun pieces(clean: String): List<String> {
        val out = mutableListOf<String>()
        for (part in clean.split(splitRx).map { it.trim() }.filter { it.isNotEmpty() }) {
            val chunks = numberComma.replace(part) { it.groupValues[1] + "\u0000" + it.groupValues[2] }.split(Regex(""",\s*""")).map { it.replace('\u0000', ',').trim() }.filter { it.isNotEmpty() }
            val merged = mutableListOf<String>()
            for (c in chunks) {
                if (merged.isNotEmpty() && addOnRx.containsMatchIn(c)) merged[merged.size - 1] = merged.last() + ", " + c else merged += c
            }
            merged.forEach { m -> out += m.split(andVerbRx).map { it.trim() }.filter { it.isNotEmpty() } }
        }
        return out
    }

    private val leadingJoin = Regex("""^(?:and|then|also)\s+""", opts)
    private val leadingVerb = Regex("""^(?:please\s+)?(?:add|schedule|plan|create|put|book|set up|remind me to|i need to|i have to|i have)\s+""", opts)
    private val spaces = Regex("""\s+""")

    /** True for a phrase in Latin letters: the English rules take it. */
    fun handles(phrase: String): Boolean =
        phrase.any { it in 'a'..'z' || it in 'A'..'Z' } && phrase.none { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }

    private fun num(s: String): Double {
        val w = s.lowercase()
        if (w == "an" || w == "a") return 1.0
        return if (w.first().isDigit()) w.replace(',', '.').toDouble() else numberWords.indexOf(w).toDouble()
    }

    private fun without(s: String, m: MatchResult?): String =
        if (m == null) s else s.substring(0, m.range.first) + " " + s.substring(m.range.last + 1)

    private fun color(word: String): EventColor = when (word.lowercase()) {
        "blue", "light blue", "sky blue" -> EventColor.Sky
        "green", "lime" -> EventColor.Lime
        "yellow" -> EventColor.Yellow
        "pink" -> EventColor.Pink
        "orange" -> EventColor.Orange
        "turquoise", "teal", "aqua" -> EventColor.Aqua
        else -> EventColor.Gray
    }

    /** The day a phrase names, relative to [today]; null when it names none. */
    internal fun day(m: MatchResult, today: LocalDate): LocalDate? {
        val g = m.groupValues
        return when {
            g[1].isNotEmpty() -> Days.shift(today, 2)
            g[2].isNotEmpty() -> today
            g[3].isNotEmpty() -> Days.shift(today, 1)
            g[4].isNotEmpty() -> {
                val target = WEEKDAYS.split('|').indexOf(g[4].lowercase())
                var ahead = (target - today.dayOfWeek.ordinal + 7) % 7
                if (ahead == 0) ahead = 7
                Days.shift(today, ahead)
            }
            g[5].isNotEmpty() -> Days.shift(today, num(g[5]).toInt())
            else -> {
                val monthWord = g[6].ifEmpty { g[9] }.lowercase()
                val dayNum = g[7].ifEmpty { g[8] }.toIntOrNull() ?: return null
                val month = months.indexOfFirst { monthWord.startsWith(it.take(3)) } + 1
                val thisYear = runCatching { LocalDate(today.year, month, dayNum) }.getOrNull() ?: return null
                if (thisYear < today) runCatching { LocalDate(today.year + 1, month, dayNum) }.getOrNull() else thisYear
            }
        }
    }

    internal fun clock(s: String): Pair<String, Int?> {
        val m = clockRx.find(s)
        if (m == null) {
            // «in the evening» alone: a usual time of that part of the day.
            val p = partOfDayRx.find(s) ?: return s to null
            val minute = when (p.value.lowercase().removePrefix("in the ")) {
                "morning" -> 9 * 60
                "afternoon" -> 14 * 60
                "evening" -> 19 * 60
                else -> 21 * 60
            }
            return without(s, p) to minute
        }
        val g = m.groupValues
        var h: Int
        var mm = 0
        when {
            g[1].isNotEmpty() -> {
                h = g[1].toInt() % 12; mm = g[2].ifEmpty { "0" }.toInt()
                if (g[3].lowercase().startsWith("p")) h += 12
            }
            g[4].isNotEmpty() -> {
                h = num(g[4]).toInt(); mm = g[5].ifEmpty { "0" }.toInt()
                // «at 3» means the afternoon: nobody books a meeting at three at night.
                if (h in 1..5) h += 12
            }
            g[6].isNotEmpty() -> { h = g[6].toInt(); mm = g[7].toInt() }
            else -> h = if (g[8].lowercase() == "midnight") 0 else 12
        }
        val part = g[9].lowercase()
        if (part.isNotEmpty() && part != "in the morning" && h in 1..11) h += 12
        if (part == "in the morning" && h == 12) h = 0
        return without(s, m) to (if (h in 0..23 && mm in 0..59) h * 60 + mm else null)
    }

    private fun words(s: String): String = " " + Regex("""[^\p{L}\p{N}]+""").replace(s.lowercase(), " ").trim() + " "

    // ---------- changing an existing event ----------

    private val shiftRx = Regex("""^(?:push|move|shift)\s+(.+?)\s+(?:(back|forward|later|earlier)\s+)?by\s+(.+?)(?:\s+(later|earlier))?$""", opts)
    private val moveRx = Regex("""^(?:move|reschedule|push)\s+(.+?)\s+to\s+(.+)$""", opts)
    private val renameRx = Regex("""^rename\s+(.+?)\s+(?:to|as)\s+(.+)$""", opts)
    private val doneRx = Regex("""^(?:mark\s+(.+?)(?:\s+as)?\s+(?:done|complete|completed|finished)|(?:tick|check)\s+off\s+(.+))$""", opts)
    private val deleteRx = Regex("""^(?:delete|remove|cancel|drop)\s+(.+)$""", opts)
    private val article = Regex("""^(?:the|my)\s+""", opts)

    private fun targets(text: String, r: InterpretRequest): List<EventSummary> {
        var target = article.replaceFirst(text.trim(), "")
        var day: LocalDate? = null
        dayRx.find(target)?.let { d -> day = day(d, r.today); target = without(target, d) }
        val (rest, start) = clock(target)
        val w = words(rest)
        if (w.isBlank()) return emptyList()
        val found = r.existing.filter { x -> (w.contains(words(x.title)) || words(x.title).contains(w)) && (day == null || x.date == day) && (start == null || x.startMinute == start) }
        val ahead = found.filter { it.date >= r.today }
        return ahead.ifEmpty { found }.sortedWith(compareBy({ it.date }, { it.startMinute ?: -1 }))
    }

    private fun edited(ids: List<EventSummary>, change: (List<String>) -> EditChange): InterpretResult {
        if (ids.isEmpty()) return none(tr("Не нашёл такое дело. Проверь название и дату."))
        return InterpretResult(
            InterpretAction.Edit,
            edit = change(ids.map(EventSummary::id)),
            clarifications = if (ids.size > 1) listOf(tr("Уточни, какое дело изменить.")) else emptyList(),
        )
    }

    private fun editCommand(clean: String, r: InterpretRequest): InterpretResult? {
        val s = clean.trimEnd('.', '!', '?', ' ')
        shiftRx.find(s)?.let { m ->
            val d = durationRx.find(m.groupValues[3]) ?: return none(tr("Скажи, на сколько сдвинуть: «Сдвинь обед на час позже»."))
            val g = d.groupValues
            val minutes = when {
                g[1].isNotEmpty() -> if (g[1].lowercase().startsWith("half")) 30 else 90
                g[2].isNotEmpty() -> kotlin.math.round(num(g[2]) * 60).toInt() + (g[3].toIntOrNull() ?: 0)
                else -> num(g[4]).toInt()
            }
            val way = (m.groupValues[2] + m.groupValues[4]).lowercase()
            val sign = if (way == "back" || way == "earlier") -1 else 1
            return edited(targets(m.groupValues[1], r)) { ids -> EditChange(ids, EditKind.Shift, shiftMin = sign * minutes) }
        }
        moveRx.find(s)?.let { m ->
            var dest = m.groupValues[2].trim()
            var date: LocalDate? = null
            dayRx.find(dest)?.let { d -> date = day(d, r.today); dest = without(dest, d).trim() }
            if (Regex("""^\d""").containsMatchIn(dest) && !Regex("""[ap]m|:""", opts).containsMatchIn(dest)) dest = "at $dest"
            val start = clock(dest).second
            if (date == null && start == null) return none(tr("Скажи, на когда перенести: «Перенеси зарядку на завтра в 10»."))
            return edited(targets(m.groupValues[1], r)) { ids -> EditChange(ids, EditKind.Move, date = date, startMinute = start) }
        }
        renameRx.find(s)?.let { m ->
            val title = m.groupValues[2].trim().replaceFirstChar { it.uppercase() }
            return edited(targets(m.groupValues[1], r)) { ids -> EditChange(ids, EditKind.Rename, title = title) }
        }
        doneRx.find(s)?.let { m -> return edited(targets(m.groupValues[1].ifEmpty { m.groupValues[2] }, r)) { ids -> EditChange(ids, EditKind.Done) } }
        deleteRx.find(s)?.let { m -> return edited(targets(m.groupValues[1], r)) { ids -> EditChange(ids, EditKind.Delete) } }
        return null
    }

    fun parse(r: InterpretRequest): InterpretResult {
        // «a.m.» would be cut by the sentence split.
        val clean = spaces.replace(r.phrase.trim(), " ").replace(Regex("""(?<![\p{L}])([ap])\.m\.""", opts)) { it.groupValues[1] + "m" }
        if (clean.isEmpty()) return none(tr("Скажи или напиши, что нужно сделать."))

        recolorRx.find(clean)?.let { m ->
            var target = m.groupValues[1]
            var day: LocalDate? = null
            dayRx.find(target)?.let { d -> day = day(d, r.today); target = without(target, d) }
            val (rest, start) = clock(target)
            val w = words(rest)
            val candidates = r.existing.filter { x ->
                w.contains(words(x.title)) && (day == null || x.date == day) && (start == null || x.startMinute == start)
            }
            if (candidates.isNotEmpty()) {
                return InterpretResult(
                    action = InterpretAction.Recolor,
                    recolor = RecolorChange(candidates.map(EventSummary::id), color(m.groupValues[2])),
                    clarifications = if (candidates.size > 1) listOf(tr("Уточни, какое дело изменить.")) else emptyList(),
                )
            }
            if (!Regex("""\d""").containsMatchIn(clean)) return none(tr("Не нашёл такое дело. Проверь название и дату."))
        }

        editCommand(clean, r)?.let { return it }

        var baseDay = r.selectedDay
        var dayNamed = false
        val drafts = pieces(clean).map { part ->
            var s = leadingJoin.replaceFirst(part, "")
            val rm = repeatRx.find(s)
            val repeat = rm?.let(::repeatOf)
            s = without(s, rm)
            dayRx.find(s)?.let { d ->
                day(d, r.today)?.let { baseDay = it; dayNamed = true }
                // «tonight» also says the time of day.
                s = if (d.value.lowercase() == "tonight") s.replaceRange(d.range, "in the evening") else without(s, d)
            }
            var color = EventColor.Gray
            (colorRx.find(s) ?: inColorRx.find(s))?.let { c -> color = color(c.groupValues[1]); s = without(s, c) }
            var dur = r.defaultDurationMin
            var named = false
            durationRx.find(s)?.let { m ->
                val g = m.groupValues
                val minutes = when {
                    g[1].isNotEmpty() -> if (g[1].lowercase().startsWith("half")) 30 else 90
                    g[2].isNotEmpty() -> kotlin.math.round(num(g[2]) * 60).toInt() + (g[3].toIntOrNull() ?: 0)
                    else -> num(g[4]).toInt()
                }
                if (minutes in 1..1440) { dur = minutes; named = true; s = without(s, m) }
            }
            val (rest, start) = clock(s)
            val title = Regex("""[,.\s]+""").replace(leadingVerb.replaceFirst(rest.trim(), ""), " ")
                .replace(Regex("""^(?:at|on|in|for)\s+|\s+(?:at|on|in|for)$""", opts), "").trim()
            EventDraft(
                title = title.replaceFirstChar { it.uppercase() },
                date = if (repeat == null) baseDay else Recurrence.first(repeat, if (dayNamed) baseDay else maxOf(r.today, r.selectedDay)),
                repeat = repeat,
                startMinute = start,
                durationMin = dur,
                color = color,
                symbol = guessSymbol(title),
                durationNamed = named,
                dayNamed = dayNamed,
            )
        }
        if (drafts.isEmpty()) return none(tr("Скажи или напиши, что нужно сделать."))
        return InterpretResult(
            action = InterpretAction.Create,
            drafts = drafts,
            warnings = buildList {
                if (drafts.any { !it.durationNamed }) add(tr("Длительность по умолчанию — {0} мин.", r.defaultDurationMin))
                if (drafts.any { it.startMinute == null }) add(tr("Без времени — попадёт в гибкие дела дня."))
            },
        )
    }

    private val symbolWords = listOf(
        EventSymbol.Sport to listOf("gym", "workout", "training", "run", "running", "jog", "climb", "swim", "pool", "football", "soccer", "fitness", "bike", "tennis", "yoga class", "sport"),
        EventSymbol.Meal to listOf("lunch", "dinner", "breakfast", "coffee", "brunch", "cafe", "restaurant", "snack", "pizza", "food"),
        EventSymbol.Book to listOf("read", "book", "study", "lesson", "class", "course", "lecture", "exam", "homework", "learn"),
        EventSymbol.Screen to listOf("meeting", "call", "standup", "stand-up", "sync", "zoom", "interview", "1:1", "catch up"),
        EventSymbol.Work to listOf("work", "project", "report", "deadline", "office", "presentation", "client"),
        EventSymbol.Leaf to listOf("rest", "walk", "yoga", "meditat", "sleep", "nap", "park", "massage", "spa", "relax"),
        EventSymbol.Bag to listOf("shop", "buy", "groceries", "parcel", "order", "pharmacy", "market", "pick up"),
        EventSymbol.Bolt to listOf("urgent", "asap", "energy"),
    )

    fun guessSymbol(title: String): EventSymbol {
        val t = title.lowercase()
        return symbolWords.firstOrNull { (_, ws) -> ws.any { w -> Regex("""(^|[^\p{L}])${Regex.escape(w)}""").containsMatchIn(t) } }?.first ?: EventSymbol.Calendar
    }

    private fun none(message: String) = InterpretResult(InterpretAction.None, clarifications = listOf(message))
}
