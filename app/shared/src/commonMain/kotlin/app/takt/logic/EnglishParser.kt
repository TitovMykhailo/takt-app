package app.takt.logic

import app.takt.domain.contracts.EditChange
import app.takt.domain.contracts.EditKind
import app.takt.domain.contracts.DayPart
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
            """(?:on\s+)?(?:the\s+)?(?:($monthRx)\s+(\d{1,2})(?:st|nd|rd|th)?|(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?($monthRx)))""" + E,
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
        """[;\n!?]+|\.(?!\d)|,?\s+and\s+then\s+|,\s*then\s+|,?\s+(?:and|then|also)\s+(?=at\s|on\s|in\s|tomorrow|today|tonight|\d)|,\s*(?=at\s+\d|tomorrow|today|tonight)""",
        opts,
    )
    /** A chunk after a comma that only adds to the one before: a colour, a length, «make it…». */
    private val addOnRx = Regex("""^(?:make it|colou?r it|paint it|highlight|mark it|in\s+(?:$colorWords)|for\s+(?:\d|an?\s|half|one|two|three)|lasting)\b""", opts)
    private val verbs = "call|ring|phone|buy|go|head|pick up|pick|send|write|draft|edit|finish|start|clean|tidy|vacuum|mop|pay|renew|cancel|sign|submit|print|scan|post|mail|ship|book|reserve|email|text|message|ping|meet|visit|take|get|do|read|cook|bake|prep|pack|unpack|walk|jog|run|swim|stretch|meditate|nap|shower|wash|iron|fold|hang|sort|file|organise|organize|fix|repair|replace|change|exchange|order|check|review|update|install|charge|prepare|plan|study|learn|revise|practice|practise|rehearse|work on|reply|answer|ask|bring|return|drop off|collect|fetch|grab|make|see|watch|listen|record|feed|water|apply|register|sign up|research|declutter|wrap|shave|brush|help|hit|swing by|put|catch|hand in|give|decorate|hoover|empty|bathe|sweep|dust|bin|top up"
    private val andVerbRx = Regex(""",?\s+(?:and|then)\s+(?=(?:(?:in\s+the\s+(?:morning|afternoon|evening)|tonight|tomorrow|later)\s+)?(?:(?:i\s+(?:need|have|got|want)\s+to|i'?ll|i\s+should|i\s+must|need\s+to|have\s+to)\s+)?(?:$verbs)\b)""", opts)
    private val numberComma = Regex("""(\d),(\d)""")

    /** «Dentist tomorrow at 10, buy bread and call mum» → three pieces; colours and lengths stay with their task. */
    private val coordRx = Regex(""",?\s+and\s+(?=(?:(?:on|at|in)\s+)?(?:the\s+)?(?:morning|afternoon|evening|tonight|today|tomorrow|monday|tuesday|wednesday|thursday|friday|saturday|sunday|\d{1,2}(?::\d{2})?(?:\s*[ap]\.?m\.?)?)\b)""", opts)
    private val repeatWordsRx = Regex("""(?i)\b(every|each|daily|weekly|weekdays|mondays|tuesdays|wednesdays|thursdays|fridays|saturdays|sundays)\b""")
    private val weekdayStartRx = Regex("""^(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""", opts)

    private fun pieces(clean: String): List<String> {
        val out = mutableListOf<String>()
        for (part in Flow.coordinate(clean, coordRx, repeatWordsRx, weekdayStartRx, "on").split(splitRx).map { it.trim() }.filter { it.isNotEmpty() }) {
            val chunks = numberComma.replace(part) { it.groupValues[1] + "\u0000" + it.groupValues[2] }.split(Regex(""",\s*""")).map { it.replace('\u0000', ',').trim() }.filter { it.isNotEmpty() }
            val merged = mutableListOf<String>()
            for (c in chunks) {
                val prev = merged.lastOrNull()
                // «buy bread, milk and eggs»: a short chunk without a verb, time or day continues the list.
                val listItem = prev != null && !c.startsWith(Flow.AFTER) && startsWithVerb(prev) && !startsWithVerb(c) && Regex("""[\p{L}']+""").findAll(c).count() <= 3 &&
                    clockRx.find(c) == null && !dayRx.containsMatchIn(c) && !c.contains(CORRECTION) && !c.contains(OPTIONAL) &&
                    !Regex("""^(?:it|that|this|i|after)\b""", opts).containsMatchIn(c)
                if (prev != null && (addOnRx.containsMatchIn(c) || listItem)) merged[merged.size - 1] = prev + ", " + c else merged += c
            }
            merged.forEach { m -> out += m.split(andVerbRx).map { it.trim() }.filter { it.isNotEmpty() }.mapIndexed { i, x -> if (i > 0) Flow.WITH + " " + x else x } }
        }
        return out
    }

    private val leadingJoin = Regex("""^(?:and|then|also)\s+""", opts)
    private val leadingVerb = Regex("""^(?:please\s+)?(?:add|schedule|create|set up|put in|pencil in)\s+""", opts)
    private val spaces = Regex("""\s+""")

    /** True for a phrase in Latin letters: the English rules take it. */
    fun handles(phrase: String): Boolean {
        // «buy продукти and call мама tonight»: mostly English words with a few others are still English.
        val ws = Regex("""\p{L}+""").findAll(phrase).map { it.value }.toList()
        val latin = ws.count { w -> w.all { it in 'a'..'z' || it in 'A'..'Z' } }
        return latin > 0 && latin * 2 > ws.size
    }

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

    internal fun clock(s: String): CommandParser.Clock {
        val m = clockRx.find(s)
        if (m == null) {
            // «in the evening» alone: a part of the day, not a clock time; its usual time is only a suggestion.
            val p = partOfDayRx.find(s) ?: return CommandParser.Clock(s, null)
            val part = when (p.value.lowercase().removePrefix("in the ")) {
                "morning" -> DayPart.Morning
                "afternoon" -> DayPart.Afternoon
                "evening" -> DayPart.Evening
                else -> DayPart.Night
            }
            return CommandParser.Clock(without(s, p), part.usual, part)
        }
        val g = m.groupValues
        var h: Int
        var mm = 0
        var bare = false
        when {
            g[1].isNotEmpty() -> {
                h = g[1].toInt() % 12; mm = g[2].ifEmpty { "0" }.toInt()
                if (g[3].lowercase().startsWith("p")) h += 12
            }
            g[4].isNotEmpty() -> {
                h = num(g[4]).toInt(); mm = g[5].ifEmpty { "0" }.toInt()
                bare = true
            }
            g[6].isNotEmpty() -> { h = g[6].toInt(); mm = g[7].toInt(); bare = !g[6].startsWith("0") }
            else -> h = if (g[8].lowercase() == "midnight") 0 else 12
        }
        var rest = without(s, m)
        // «in the evening at eight»: the part of the day said before the hour.
        val part = g[9].lowercase().ifEmpty {
            partOfDayRx.find(rest)?.let { p -> rest = without(rest, p); p.value.lowercase().let { v -> if (v.startsWith("in the ") || v == "at night" || v == "tonight") v else "in the $v" } } ?: ""
        }
        if (part.isNotEmpty() && part != "in the morning" && h in 1..11) h += 12
        if (part == "in the morning" && h == 12) h = 0
        if (h !in 0..23 || mm !in 0..59) return CommandParser.Clock(rest, null)
        // «at 3» is the afternoon, «at half past six» may be either: see [Halves.guess].
        if (part.isEmpty() && bare) {
            val g = Halves.guess(h, mm, s)
            return CommandParser.Clock(rest, g.start, choices = g.choices, other = g.other)
        }
        return CommandParser.Clock(rest, h * 60 + mm)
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
            val start = clock(dest).start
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


    private val leadArticle = Regex("""^(?:the|a|an)\s+""", opts)
    private const val CORRECTION = "\u27F2"
    private const val OPTIONAL = "\u2756"
    private val correctionRx = Regex(
        """\s*(?:,\s*(?:no\s+wait|no|sorry|wait|oops|nope)(?=[\s,])|,?\s*$B(?:no\s+wait|actually|i\s+mean|or\s+rather|scratch\s+that|make\s+that|correction)$E)[\s,]*(?:(?:make\s+it|let'?s\s+say|better|rather)\s+)?""",
        opts,
    )
    private val optionalRx = Regex(""",?\s*$B(?:if\s+(?:i\s+have|there'?s|there\s+is|i\s+get|i\s+find)\s+(?:the\s+|some\s+)?time|if\s+possible|time\s+permitting|if\s+i\s+can|if\s+i\s+manage|when\s+i\s+have\s+time)$E[\s,]*""", opts)
    private val importantRx = Regex(B + """(?:urgent(?:ly)?|important(?:ly)?|asap|definitely|top\s+priority|high\s+priority|first\s+priority)$E[:!,]?""", opts)
    private val afterRx = Regex("""^(?:right\s+|straight\s+|just\s+)?after\s+(?:that|it|this|him|her|them|which)$E[\s,]*""", opts)
    private val avoidRx = Regex(""",?\s*$B(?:but\s+)?(?:not\s+on|except(?:\s+on)?|anything\s+but)\s+($WEEKDAYS)s?$E""", opts)
    private val byDayRx = Regex(B + """by\s+(?:($WEEKDAYS)|(tomorrow)|(the\s+end\s+of\s+(?:the|this)\s+week|end\s+of\s+(?:the\s+)?week|the\s+weekend))""" + E, opts)
    private val byTimeRx = Regex(B + """(?:(?:by|before)\s+(?:(lunch|lunchtime|noon|midday)|(the\s+evening|tonight|end\s+of\s+(?:the\s+)?day|eod)|(\d{1,2})(?::(\d{2}))?\s*(am|pm)?))""" + E, opts)
    private val filler = Regex(
        """^(?:(?:okay|ok|so|um+|uh+|er+|erm|hmm+|like|you\s+know|well|right|and|also|then|first|firstly|first\s+of\s+all|next|finally|lastly|plus|oh)[\s,]+)*""" +
            """(?:i\s+have\s+(?=an?\s)|i'?ve\s+got\s+(?=an?\s)|there'?s\s+(?=an?\s)|(?:i\s+)?(?:need|have|got|want|ought)\s+to\s+|i\s+should\s+|i\s+must\s+|must\s+|gotta\s+|remember\s+to\s+|don'?t\s+forget\s+(?:to\s+|about\s+)?(?:the\s+)?|remind\s+me\s+(?:to\s+|about\s+|of\s+)?(?:the\s+)?)*""",
        opts,
    )
    private val aside = Regex("""^(?:(?:i|forgot|you|know|like|um+|uh+|er+|so|okay|ok|well|whatever|that's|thats|it|all|it'll|itll|take|takes|about|roughly|around|or|maybe|probably|oh|hmm+|this|that|something|ish|should|would|will|might|gonna|going|to|need|needs|be)\s*)*[.!?]*$""", opts)
    private val trailingJoin = Regex("""\s+(?:and|or|but|then|also|plus)$""", opts)
    /** «find two hours for the project» → «Project». */
    private val forRx = Regex("""^(?:find|block|carve\s+out|set\s+aside|reserve|make|book)\s+(?:some\s+)?(?:time\s+)?for\s+(?:the\s+|my\s+)?""", opts)
    private val wordNum = "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
    private fun hour(w: String): Int = w.toIntOrNull() ?: (numberWords.indexOf(w.lowercase()))
    private val halfPastRx = Regex(B + """(?:at\s+)?(?:(half|quarter)\s+past|(quarter)\s+to|(half))\s+(\d{1,2}|$wordNum)""" + E, opts)
    private val hourMinRx = Regex(B + """at\s+(\d{1,2}|$wordNum)\s+(o'?clock|oh\s+five|fifteen|thirty|forty[\s-]?five|forty|twenty|ten|fifty)""" + E, opts)
    private val wordAmPm = Regex(B + """($wordNum)\s*(am|pm)""" + E, opts)
    private val dotTime = Regex("""(?<![\d.])(\d{1,2})\.(\d{2})(?![\d.])""")
    private val rangeRx = Regex(B + """from\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\s+(?:to|till|until|-)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""" + E, opts)
    private val inHoursRx = Regex(B + """in\s+(?:(an|one|a\s+couple\s+of|two|three|\d+)\s+hours?|(half\s+an\s+hour)|(\d+|ten|fifteen|twenty|thirty|forty)\s+min(?:ute)?s?)""" + E, opts)
    private val inWeeksRx = Regex(B + """in\s+(?:(a|one)\s+week|(\d+|two|three|four)\s+weeks|a\s+couple\s+of\s+(days|weeks))""" + E, opts)
    private val fuzzy = listOf(
        Regex(B + """(?:first\s+thing\s+in\s+the\s+morning|first\s+thing|early\s+(?:in\s+the\s+)?morning|this\s+morning)""" + E, opts) to "in the morning",
        Regex(B + """(?:later\s+this\s+afternoon|this\s+afternoon|later\s+today|after\s+lunch)""" + E, opts) to "in the afternoon",
        Regex(B + """(?:this\s+evening|after\s+work|after\s+dinner)""" + E, opts) to "in the evening",
        Regex(B + """(?:before\s+bed|late\s+at\s+night|late\s+tonight)""" + E, opts) to "at night",
        Regex(B + """(?:at\s+lunch(?:time)?)""" + E, opts) to "at noon",
        Regex(B + """(?:tomorrow\s+morning)""" + E, opts) to "tomorrow in the morning",
        Regex(B + """(?:tomorrow\s+evening)""" + E, opts) to "tomorrow in the evening",
        Regex(B + """(?:tomorrow\s+afternoon)""" + E, opts) to "tomorrow in the afternoon",
    )

    private fun on(d: LocalDate) = "on ${months[d.month.ordinal]} ${d.day}"

    internal fun prepare(phrase: String, today: LocalDate, avoid: MutableSet<Int>, now: Int?): String {
        var s = SpokenDates.english(phrase)
        s = dotTime.replace(s) { m -> "${m.groupValues[1]}:${m.groupValues[2]}" }
        // «around 10», «at about five»: an approximate time is still the time.
        s = Regex(B + """(?:at\s+)?(?:around|about|roughly|approximately|ish)\s+(?=\d|(?:$wordNum)$E)""", opts).replace(s, "at ")
        s = Regex(B + """at\s+(\d{1,2})\s+(\d{2})(?!\s*min)""" + E, opts).replace(s) { m -> "at ${m.groupValues[1]}:${m.groupValues[2]}" }
        s = Regex(B + """(in\s+the\s+(?:morning|afternoon|evening)|tonight)\s*,\s*(?=at\s)""", opts).replace(s) { m -> m.groupValues[1] + " " }
        s = wordAmPm.replace(s) { m -> "${hour(m.groupValues[1])} ${m.groupValues[2]}" }
        s = halfPastRx.replace(s) { m ->
            val h = hour(m.groupValues[4])
            when {
                m.groupValues[2].isNotEmpty() -> "at ${if (h <= 1) 12 else h - 1}:45"
                m.groupValues[1].lowercase() == "quarter" -> "at $h:15"
                else -> "at $h:30"
            }
        }
        s = hourMinRx.replace(s) { m ->
            val mm = when (val w = m.groupValues[2].lowercase().replace('-', ' ').replace(Regex("""\s+"""), " ")) {
                "o'clock", "oclock" -> 0; "oh five" -> 5; "ten" -> 10; "fifteen" -> 15; "twenty" -> 20; "thirty" -> 30; "forty" -> 40; "forty five" -> 45; "fifty" -> 50
                else -> 0
            }
            "at ${hour(m.groupValues[1])}:${mm.toString().padStart(2, '0')}"
        }
        s = rangeRx.replace(s) { m ->
            fun at(h: String, mm: String, ap: String): Int {
                var x = h.toInt() % 12
                if (ap.lowercase() == "pm" || (ap.isEmpty() && x in 1..5)) x += 12
                if (ap.isEmpty() && h.toInt() >= 12) x = h.toInt()
                return x * 60 + (mm.toIntOrNull() ?: 0)
            }
            val g = m.groupValues
            val a = at(g[1], g[2], g[3].ifEmpty { g[6] }); val b = at(g[4], g[5], g[6])
            val len = (b - a).let { if (it <= 0) it + 720 else it }
            "at ${a / 60}:${(a % 60).toString().padStart(2, '0')} for $len minutes"
        }
        if (now != null) s = inHoursRx.replace(s) { m ->
            val g = m.groupValues
            val add = when {
                g[2].isNotEmpty() -> 30
                g[1].isNotEmpty() -> 60 * when (g[1].lowercase()) { "an", "one" -> 1; "a couple of", "two" -> 2; "three" -> 3; else -> g[1].toIntOrNull() ?: 1 }
                else -> g[3].toIntOrNull() ?: mapOf("ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40)[g[3].lowercase()] ?: 0
            }
            val at = ((now + add + 4) / 5 * 5).coerceAtMost(23 * 60 + 55)
            "at ${at / 60}:${(at % 60).toString().padStart(2, '0')}"
        }
        s = inWeeksRx.replace(s) { m ->
            val g = m.groupValues
            val days = when {
                g[1].isNotEmpty() -> 7
                g[2].isNotEmpty() -> 7 * (g[2].toIntOrNull() ?: (listOf("two", "three", "four").indexOf(g[2].lowercase()) + 2))
                g[3].lowercase() == "days" -> 2
                else -> 14
            }
            "in $days days"
        }
        s = Regex(B + """next\s+week""" + E, opts).replace(s) { on(Days.shift(Days.weekStart(today), 7)) }
        s = Regex(B + """(?:this|on\s+the|at\s+the|over\s+the)\s+weekend""" + E, opts).replace(s) { on(Days.shift(today, maxOf(0, 5 - today.dayOfWeek.ordinal))) }
        for ((rx, to) in fuzzy) s = rx.replace(s, to)
        s = avoidRx.replace(s) { m -> avoid += WEEKDAYS.split('|').indexOf(m.groupValues[1].lowercase()) + 1; " " }
        s = optionalRx.replace(s) { m -> (if (m.value.trimStart().startsWith(",")) ", " else " ") + "$OPTIONAL " }
        s = correctionRx.replace(s) { " $CORRECTION " }
        return TakenBack.drop(s, CORRECTION, dayRx)
    }

    private fun deadlineDay(m: MatchResult, today: LocalDate): LocalDate {
        val g = m.groupValues
        return when {
            g[1].isNotEmpty() -> {
                var ahead = (WEEKDAYS.split('|').indexOf(g[1].lowercase()) - today.dayOfWeek.ordinal + 7) % 7
                if (ahead == 0) ahead = 7
                Days.shift(today, ahead)
            }
            g[2].isNotEmpty() -> Days.shift(today, 1)
            g[3].lowercase().contains("weekend") -> Days.shift(today, maxOf(0, 5 - today.dayOfWeek.ordinal))
            else -> Days.shift(today, 6 - today.dayOfWeek.ordinal)
        }
    }

    private fun deadlineTime(m: MatchResult): Int? {
        val g = m.groupValues
        return when {
            g[1].isNotEmpty() -> 12 * 60
            g[2].isNotEmpty() -> 18 * 60
            else -> {
                var h = g[3].toIntOrNull() ?: return null
                val mm = g[4].ifEmpty { "0" }.toInt()
                if (g[5].lowercase() == "pm" && h < 12) h += 12
                if (g[5].isEmpty() && h in 1..7) h += 12
                if (h in 0..24 && mm in 0..59) minOf(h * 60 + mm, 1440) else null
            }
        }
    }

    private val verbRx by lazy { Regex("""^(?:$verbs)$""", opts) }
    private fun startsWithVerb(s: String): Boolean = Regex("""[\p{L}']+""").find(s)?.value?.let { verbRx.matches(it) } ?: false

    /** «call mum call dad» (the same verb again), «at 10 standup at 12 lunch», «shower at 10 and work at 11». */
    private fun runOn(piece: String): List<String> {
        val ws = Regex("""[\p{L}']+""").findAll(piece).toList()
        val first = ws.firstOrNull()?.value?.lowercase()
        if (first != null && verbRx.matches(first)) {
            ws.drop(2).firstOrNull { it.value.lowercase() == first }?.let { w ->
                return listOf(piece.substring(0, w.range.first)) + runOn(piece.substring(w.range.first))
            }
        }
        // «clean the kitchen do the laundry»: a second verb after a few words starts a new task, unless it is a noun
        // here («go for a run», «take the car in for a check»).
        if (first != null && verbRx.matches(first)) {
            val nouny = setOf("a", "an", "the", "my", "your", "his", "her", "our", "their", "for", "some", "of", "to", "and", "i", "we", "you", "it", "will", "can", "'ll", "please", "me", "this", "that", "no", "quick", "big", "little", "in", "on", "at", "by", "with")
            for (i in 3 until ws.size) {
                if (!verbRx.matches(ws[i].value)) continue
                if (ws[i - 1].value.lowercase() in nouny || verbRx.matches(ws[i - 1].value)) continue
                return listOf(piece.substring(0, ws[i].range.first)) + runOn(piece.substring(ws[i].range.first))
            }
        }
        val clocks = Regex(B + """at\s+\d{1,2}(?::\d{2})?(?:\s*[ap]m)?""" + E, opts).findAll(piece).toList()
        if (clocks.size >= 2) {
            val between = piece.substring(clocks[0].range.last + 1, clocks[1].range.first)
            Regex("""\s+(?:and|then)\s+""", opts).find(between)?.let { j ->
                val cut = clocks[0].range.last + 1 + j.range.first
                return listOf(piece.substring(0, cut)) + runOn(piece.substring(cut + j.value.length))
            }
            val titled = { t: String -> Regex("""\p{L}{3,}""").findAll(t.replace(Regex(B + """at\s+\d{1,2}(?::\d{2})?""", opts), " ")).any() }
            val before = piece.substring(0, clocks[1].range.first)
            val after = piece.substring(clocks[1].range.last + 1)
            if (titled(before) && titled(after)) return listOf(before) + runOn(piece.substring(clocks[1].range.first))
        }
        return listOf(piece)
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
        val avoid = mutableSetOf<Int>()
        val said = prepare(Flow.enDates(Flow.en(clean), r.today), r.today, avoid, r.nowMinute)
        var lastPart: DayPart? = null

        fun build(part: String): EventDraft {
            var t0 = part.trim()
            var after = false
            var with = false
            while (t0.startsWith(Flow.AFTER) || t0.startsWith(Flow.WITH) || t0.startsWith(Flow.SAME)) {
                if (t0.startsWith(Flow.AFTER)) after = true else if (t0.startsWith(Flow.WITH)) with = true
                t0 = t0.drop(1).trimStart()
            }
            var s = leadingJoin.replaceFirst(t0, "")
            afterRx.find(s)?.let { after = true; s = without(s, it) }
            val optional = s.contains(OPTIONAL).also { s = s.replace(OPTIONAL, " ") }
            var important = false
            importantRx.find(s)?.let { important = true; s = without(s, it) }
            var deadline: LocalDate? = null
            var deadlineMinute: Int? = null
            byDayRx.find(s)?.let { m -> deadline = deadlineDay(m, r.today); s = without(s, m) }
            var endOfDay = false
            byTimeRx.find(s)?.let { m ->
                deadlineMinute = deadlineTime(m)
                // «до конца дня», «by end of day»: the day itself is the deadline.
                endOfDay = Regex("""(?i)(конц\p{L}*\s+дня|кінц\p{L}*\s+дня|end\s+of\s+(?:the\s+)?day|eod)""").containsMatchIn(m.value)
                s = without(s, m)
            }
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
            var clk = clock(s)
            if (with && clk.start == null) lastPart?.let { p -> clk = clk.copy(start = p.usual, part = p) }
            lastPart = if (clk.start == null) lastPart else clk.part
            val rest = clk.text
            // Commas inside a title stay («Buy bread, milk and eggs»).
            var title = Regex("""\s*,[\s,]*""").replace(Regex("""[.\s]+""").replace(leadingVerb.replaceFirst(rest.trim(), ""), " "), ", ").trim(' ', ',')
                .replace(Regex("""^(?:at|on|in|for)\s+|\s+(?:at|on|in|for)$""", opts), "").trim()
            title = filler.replace(title, "").trim(' ', ',', ':')
            title = trailingJoin.replace(title, "").trim(' ', ',')
            title = forRx.replace(title, "")
            if (aside.matches(title)) title = ""
            var date = if (repeat == null) baseDay else Recurrence.first(repeat, if (dayNamed) baseDay else maxOf(r.today, r.selectedDay))
            while (repeat == null && date.dayOfWeek.ordinal + 1 in avoid && avoid.size < 7) date = Days.shift(date, 1)
            val (start, choices) = Halves.settle(clk.start, clk.choices, clk.other, date, r, repeating = repeat != null)
            return EventDraft(
                title = title.replaceFirstChar { it.uppercase() },
                date = date,
                repeat = repeat,
                startMinute = start,
                part = clk.part,
                timeChoices = choices,
                durationMin = dur,
                color = color,
                symbol = if (important) EventSymbol.Bolt else guessSymbol(title),
                durationNamed = named,
                dayNamed = dayNamed,
                after = after,
                deadline = deadline?.takeIf { it >= date } ?: (if (endOfDay) date else null),
                deadlineMinute = deadlineMinute,
                important = important,
                optional = optional,
            )
        }

        val drafts = Speech.assemble(pieces(said).flatMap(::runOn), CORRECTION, ::build, ::startsWithVerb, { dayRx.containsMatchIn(it) }, prepareFix = { fix ->
            // «Yoga at 7 pm, actually 8»: a bare number corrects the time.
            val f = Regex("""^\s*(?:make\s+(?:it|that)|let'?s\s+say|say|rather|more\s+like)\s+""", opts).replace(fix, "")
            if (Regex("""^\s*(?:\d{1,2}(?::\d{2})?|$spoken)(?:\s*(?:[ap]m|o'?clock|in\s+the\s+(?:morning|afternoon|evening)|at\s+night|tonight))?\s*$""", opts).matches(f)) "at ${f.trim()}" else f
        }, day = { baseDay }, setDay = { baseDay = it }).map { d -> d.copy(title = leadArticle.replaceFirst(d.title, "").replaceFirstChar { it.uppercase() }) }
        if (drafts.isEmpty()) return none(tr("Скажи или напиши, что нужно сделать."))
        val wanted = drafts.filter { !Speech.negationRx.containsMatchIn(it.title) && !Speech.instructionRx.matches(it.title) }
        if (wanted.isEmpty()) return none(tr("«{0}» — это не новое дело. Чтобы убрать дело, скажи «удали …».", drafts.first().title))
        return InterpretResult(
            action = InterpretAction.Create,
            drafts = wanted,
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
        EventSymbol.Phone to listOf("call", "phone", "ring"),
        EventSymbol.Screen to listOf("meeting", "standup", "stand-up", "sync", "zoom", "interview", "1:1", "catch up"),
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
