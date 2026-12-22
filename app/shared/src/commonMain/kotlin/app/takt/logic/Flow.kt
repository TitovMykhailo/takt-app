package app.takt.logic

/**
 * The first pass over recognised speech, before tasks are cut out of it (Russian and Ukrainian; [en] for English).
 * It fixes what recognition typically breaks, drops fillers in the middle of speech, turns negated days into the
 * day meant, and marks the joins between tasks:
 * - «потом», «после этого», «then» → a new task with [AFTER] (it starts after the one before);
 * - «а ещё», «и ещё», «also» → a new task;
 * - a second verb in a run («убраться в квартире постирать шторы») → a new task.
 * Fixed rules over word classes, not phrases: each one is checked on whole sets of speech (VoiceEvalTest).
 */
object Flow {
    /** Starts a piece that goes right after the previous task. */
    const val AFTER = "\u21D2"
    /** Starts a piece joined to the previous one by «и»: it shares its part of the day. */
    const val WITH = "\u2295"
    /**
     * Starts a piece joined to the previous one by «и / and» in front of a time or a day («утром и вечером»,
     * «сегодня и завтра», «в понедельник и среду»). When the piece names no action of its own it is the same
     * action at another time ([Speech.assemble]).
     */
    const val SAME = "\u2297"

    /** Turns «X и <time or day>» into a piece boundary marked [SAME]; not inside a repeat («каждый пн и чт»). */
    fun coordinate(s: String, join: Regex, repeatWords: Regex, weekday: Regex, needsPreposition: String?): String = join.replace(s) { m ->
        val before = s.substring(0, m.range.first)
        val clause = before.substring(maxOf(before.lastIndexOf(','), before.lastIndexOf(';'), before.lastIndexOf('.')) + 1)
        if (repeatWords.containsMatchIn(clause)) return@replace m.value
        val rest = s.substring(m.range.last + 1)
        val prep = if (needsPreposition != null && weekday.find(rest)?.range?.first == 0) "$needsPreposition " else ""
        "; $SAME $prep"
    }

    private val opts = setOf(RegexOption.IGNORE_CASE)
    private const val B = """(?<![\p{L}\p{N}'])"""
    private const val E = """(?![\p{L}\p{N}'])"""

    // ---------- recognition errors ----------

    /** Day words recognition often spells wrong; only these are corrected, never into each other. */
    private val ruDays = listOf(
        "завтра", "послезавтра", "сегодня", "понедельник", "вторник", "среду", "четверг", "пятницу", "субботу", "воскресенье",
        "післязавтра", "сьогодні", "понеділок", "вівторок", "середу", "четвер", "п'ятницю", "суботу",
    )
    /** Real words a letter away from a day word. */
    private val realWords = setOf(
        "неделю", "недели", "неделя", "неделе", "неділю", "неділя", "неділі", "середа", "среда", "среды", "середи", "четверть", "чверть",
        "завтрак", "завтраки", "сегодня", "четверга", "пятницы", "субботы", "вторника", "суботи", "п'ятниці", "середи", "четверга",
    )
    private val misheard = mapOf("восем" to "восемь", "весем" to "восемь", "дивять" to "девять", "дисять" to "десять", "завтро" to "завтра")

    private fun distance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 1) return 2
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        return d[a.length][b.length]
    }

    private val wordRx = Regex("""[\p{L}']+""")
    private val glued = Regex(B + """(в|во|у|до|к|на)(понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье|понеділок|вівторок|середу|четвер|п'ятницю|суботу|неділю)""" + E, opts)
    private val split = Regex(B + """(по|за|при|пере|вы|от|ви|на)\s+(\p{L}{3,}(?:ить|ать|ять|еть|ться|тись|ити|ати|іти|яти))""" + E, opts)
    private val knownSplit = setOf("по", "за", "при", "пере", "вы", "от", "ви")

    /** «завтро» → «завтра», «вчетверг» → «в четверг», «по звонить» → «позвонить». */
    fun asr(s: String): String {
        var t = glued.replace(s) { m -> m.groupValues[1] + " " + m.groupValues[2] }
        t = split.replace(t) { m -> if (m.groupValues[1].lowercase() in knownSplit) m.groupValues[1] + m.groupValues[2] else m.value }
        t = wordRx.replace(t) { m ->
            val w = m.value.lowercase()
            misheard[w]?.let { return@replace it }
            if (w.length < 5 || w in ruDays || w in realWords) m.value
            // Only a changed or missing letter («сриду», «пісязавтра»); a longer word is another word («завтрак»).
            else ruDays.firstOrNull { it.length >= 5 && w.length <= it.length && distance(w, it) == 1 && it.first() == w.first() }?.let { fix ->
                if (m.value.first().isUpperCase()) fix.replaceFirstChar { it.uppercase() } else fix
            } ?: m.value
        }
        return t
    }

    // ---------- Russian and Ukrainian ----------

    /** Fillers anywhere in speech; the ones at the start of a task are removed later as before. */
    private val midFiller = Regex(
        B + """(?:(?:ну|это)\s+)?(?:как\s+его|як\s+його|цей\s+як\s+його|это\s+самое|оце\s+саме|в\s+общем|загалом|короче|коротше|значит|значить|типа|типу|блин|блін|ну\s+там|ну\s+это|ну\s+цей|ну\s+в\s+общем|короч|так\s+сказать|прям)""" + E + """[\s,]*""",
        opts,
    )
    private val lonelyNu = Regex("""(?<=\s)(?:ну|э+|ээ|мм+)(?=\s)""", opts)

    private val afterJoin = Regex(
        """,?\s*""" + B + """(?:а\s+|и\s+|і\s+|й\s+)?(?:сразу\s+|одразу\s+)?(?:потом|потім|затем|после\s+этого|після\s+цього|опісля|а\s+после|далее|далі)""" + E + """\s*,?\s*""",
        opts,
    )
    private val alsoJoin = Regex(
        """,?\s*""" + B + """(?:(?:а|и|і|й)\s+)?(?:ещё|еще|ще)\s+(?:(?:надо|нужно|треба|потрібно)\s+)?(?=\p{L})""",
        opts,
    )
    private val modalJoin = Regex(
        """(?<=\p{L}{3})\s+(?=(?:(?:и|і|й|а)\s+)?(?:не\s+забыть|не\s+забути|не\s+забудь|надо|нужно|треба|потрібно)\s+\p{L}{3,}(?:ть|ти|чь|ться|тись|тися)""" + E + """)""",
        opts,
    )
    /** Words after which «надо …» belongs to the same task: «мне надо», «ещё нужно». */
    private val modalOwner = Regex("""(?:^|\s)(?:мне|мені|я|нам|нам|ещё|еще|ще|тоже|теж|так|ну|а|и|і|потом|потім|сегодня|сьогодні|завтра|вечером|утром|ввечері|зранку|обязательно|обов'язково|срочно|терміново|очень|дуже|ведь|же|бы|б|тут|там)$""", opts)

    /** «не в среду, а в четверг» → «в четверг». */
    private val negatedDay = Regex(
        B + """не\s+(?:в|во|у|на)?\s*(?:понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье|завтра|сегодня|понеділок|вівторок|середу|четвер|п'ятницю|суботу|неділю|сьогодні)\s*,?\s*(?:а|але|лучше|краще)\s+""",
        opts,
    )

    fun ru(phrase: String): String {
        var s = asr(phrase)
        s = negatedDay.replace(s, " ")
        s = midFiller.replace(s, " ")
        s = lonelyNu.replace(s, " ")
        // «потом» at the very start is only a filler.
        s = Regex("""^\s*(?:а\s+)?(?:потом|потім|затем)\s+""", opts).replace(s, "")
        s = afterJoin.replace(s) { m -> if (m.range.first == 0) " " else ", $AFTER " }
        s = alsoJoin.replace(s) { m -> if (m.range.first == 0) " " else ", " }
        s = modalJoin.replace(s) { m -> if (modalOwner.containsMatchIn(s.substring(0, m.range.first))) m.value else ", " }
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    private val notVerb = setOf(
        "часть", "сеть", "мать", "путь", "суть", "кровать", "тетрадь", "ведь", "опять", "пять", "шесть", "семь", "память",
        "область", "очередь", "площадь", "лошадь", "дочь", "ночь", "мощь", "помощь", "речь", "печь", "вещь", "есть", "нить", "медь",
        "дети", "діти", "пути", "сети", "кости", "гости", "части", "мати", "ти", "сьогодні", "почти", "пути", "квартиру", "десять",
        "двадцать", "тридцать", "девять", "восемь", "одиннадцать", "двенадцать", "свадьбу", "тридцять", "двадцять", "дев'ять", "вісім",
        "дванадцять", "одинадцять", "сім", "шість", "п'ять", "осіть", "ось", "чоловіка", "грудь", "печать", "бить", "жить",
        "листи", "квіти", "звіти", "тести", "документи", "продукти", "фрукти", "білети", "предмети", "пакети", "торти", "контракти", "проекти",
        "проєкти", "клієнти", "студенти", "моменти", "ремонти", "паспорти", "пости", "мости", "гості", "кості", "сети", "кости", "гости", "мести",
    )
    private val infinitive = Regex("""^\p{L}{3,}(?:ть|ти|чь|ться|тись|тися)$""", opts)
    /** Motion verbs keep the purpose with them: «сходить в магазин купить хлеба» is one task. */
    private val motion = Regex(
        """^(?:сходить|пойти|поехать|съездить|заехать|зайти|забежать|заскочить|сбегать|сгонять|выйти|піти|сходити|поїхати|з'їздити|заїхати|зайти|забігти|заскочити|збігати|вийти|поїду|пойду|еду|іду|иду)$""",
        opts,
    )
    private fun isVerb(w: String) = infinitive.matches(w) && w.lowercase() !in notVerb

    /**
     * A second infinitive with words before it starts a new task: «убраться в квартире постирать шторы».
     * Not after a motion verb close by («заехать к маме забрать банки») and not right after another verb
     * («пойти купить»).
     */
    fun verbs(piece: String): List<String> {
        val ws = wordRx.findAll(piece).toList()
        val firstVerb = ws.indexOfFirst { isVerb(it.value) }
        if (firstVerb < 0) return listOf(piece)
        for (i in firstVerb + 2 until ws.size) {
            if (!isVerb(ws[i].value)) continue
            val prevVerbIdx = (i - 1 downTo firstVerb).first { isVerb(ws[it].value) }
            if (prevVerbIdx == i - 1) continue
            if (motion.matches(ws[prevVerbIdx].value) && i - prevVerbIdx <= 4) continue
            // «чтобы купить», «щоб купити»: a purpose, not a new task.
            if (ws[i - 1].value.lowercase() in setOf("чтобы", "щоб", "чтоб", "аби", "не")) continue
            val cut = ws[i].range.first
            return listOf(piece.substring(0, cut)) + verbs(piece.substring(cut))
        }
        return listOf(piece)
    }

    // ---------- English ----------

    private val enFiller = Regex(
        B + """(?:um+|uh+|erm|er|hmm+|you\s+know|i\s+mean\s+like|i\s+dunno|i\s+don'?t\s+know|so\s+yeah|kinda|sort\s+of|basically|literally|anyway|anyways|i\s+gotta|gotta|i\s+got\s+to|i'?ve\s+got\s+to|i\s+have\s+to|i\s+need\s+to|i'?ll\s+need\s+to|maybe)""" + E + """[\s,]*""",
        opts,
    )
    private val enLike = Regex(B + """like\s+(?=(?:at|on|in|to|the|a|maybe|$EN_VERBS)\b)""", opts)
    private val enAfter = Regex(""",?\s*""" + B + """(?:and\s+)?(?:then|after\s+that|afterwards|right\s+after\s+that|after\s+which)""" + E + """\s*,?\s*""", opts)
    private val enAlso = Regex(""",?\s*""" + B + """(?:and\s+)?(?:also|plus)\s+(?=\p{L})""", opts)
    private val enNegatedDay = Regex(
        B + """not\s+(?:on\s+)?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday|today|tomorrow)\s*,?\s*(?:but\s+|rather\s+|actually\s+)?(?=(?:on\s+)?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday|today|tomorrow))""",
        opts,
    )
    private val enNumbers = "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
    private val enGluedAt = Regex(B + """at($enNumbers|\d{1,2})""" + E, opts)
    private val enFor = Regex(B + """at\s+for(?=\s+(?:thirty|fifteen|forty|o'?clock|pm|am|p\.m|a\.m)\b|\s*$|\s+(?:with|to|for)\b)""", opts)
    private val enBuy = Regex("""^\s*by\s+(?=(?:some\s+)?(?:milk|bread|eggs|groceries|food|a\s+|an\s+|the\s+|new\s+|some\s+)\b)""", opts)
    private val enAnd = Regex(B + """n""" + E)

    /** English: fillers, joins, «not Wednesday, Thursday», recognition slips («atten», «at for thirty», «by milk»). */
    fun en(phrase: String): String {
        var s = phrase
        s = enGluedAt.replace(s) { m -> "at " + m.groupValues[1] }
        s = enFor.replace(s, "at four")
        s = enBuy.replace(s, "buy ")
        s = enAnd.replace(s, "and")
        s = enNegatedDay.replace(s, "")
        s = enFiller.replace(s, " ")
        s = enLike.replace(s, "")
        s = Regex("""^\s*(?:and\s+)?(?:then)\s+""", opts).replace(s, "")
        s = enAfter.replace(s) { m -> if (m.range.first == 0) " " else ", $AFTER " }
        s = enAlso.replace(s) { m -> if (m.range.first == 0) " " else ", " }
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    private val enOrd = listOf(
        "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth", "eleventh", "twelfth",
        "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth", "twentieth",
    )
    private val enOrdRx = """(\d{1,2})(?:st|nd|rd|th)|((?:twenty|thirty)[\s-]+)?(${enOrd.joinToString("|")})|(twentieth|thirtieth)"""
    private val enMonthDay = Regex(
        B + """(on|by|before|until|till|for)?\s*the\s+(?:$enOrdRx)(?:\s+of\s+(?:the\s+|this\s+)?month)?(?!\s+of\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec))""" + E,
        opts,
    )
    private val enMonths = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
    private val enHolidays = listOf(
        Regex(B + """christmas\s+eve""" + E, opts) to (12 to 24),
        Regex(B + """(?:christmas(?:\s+day)?|xmas(?:\s+day)?)""" + E, opts) to (12 to 25),
        Regex(B + """boxing\s+day""" + E, opts) to (12 to 26),
        Regex(B + """new\s+year'?s\s+eve""" + E, opts) to (12 to 31),
        Regex(B + """new\s+year'?s(?:\s+day)?""" + E, opts) to (1 to 1),
        Regex(B + """valentine'?s(?:\s+day)?""" + E, opts) to (2 to 14),
    )
    private val enBeforeNewYear = Regex(B + """(?:by|before|until)\s+(?:the\s+)?(?:new\s+year|end\s+of\s+(?:the\s+)?year)""" + E, opts)

    /** «on the 22nd», «by the twenty third», «christmas eve», «before new year» → «on december 22» and so on. */
    fun enDates(phrase: String, today: kotlinx.datetime.LocalDate): String {
        fun md(month: Int, day: Int): String {
            var y = today.year
            val d = runCatching { kotlinx.datetime.LocalDate(y, month, day) }.getOrNull() ?: return ""
            if (d < today) y++
            return enMonths[month - 1] + " " + day
        }
        var s = enBeforeNewYear.replace(phrase) { "by " + md(12, 31) }
        for ((rx, d) in enHolidays) s = rx.replace(s) { m ->
            val before = s.substring(0, m.range.first).trimEnd()
            val prep = if (Regex("""(?:on|by|before|until|for)$""", opts).containsMatchIn(before)) "" else "on "
            prep + md(d.first, d.second) + (if (m.value.lowercase().contains("party") ) " party" else "")
        }
        s = enMonthDay.replace(s) { m ->
            val g = m.groupValues
            val n = when {
                g[2].isNotEmpty() -> g[2].toInt()
                g[4].isNotEmpty() -> enOrd.indexOf(g[4].lowercase()) + 1 + when (g[3].trim().lowercase()) { "twenty" -> 20; "thirty" -> 30; else -> 0 }
                g[5].lowercase() == "twentieth" -> 20
                else -> 30
            }
            if (n !in 1..31) return@replace m.value
            var month = today.monthNumber
            var year = today.year
            if (n < today.dayOfMonth) { month++; if (month > 12) { month = 1; year++ } }
            val prep = g[1].ifEmpty { "on" }
            "$prep " + enMonths[month - 1] + " " + n
        }
        // «every morning», «every night»: every day, at that part of it.
        s = Regex(B + """every\s+(morning|evening|night|afternoon)""" + E, opts).replace(s) { m -> "every day " + (if (m.groupValues[1].lowercase() == "night") "at night" else "in the " + m.groupValues[1]) }
        s = Regex(B + """(?:it'?s|that'?s|this\s+is)\s+(?=(?:really\s+|very\s+|super\s+)?(?:urgent|important))""", opts).replace(s, "")
        s = Regex(B + """absolutely\s+(?:has|have|needs?)\s+to\s+be\s+done""" + E, opts).replace(s, "urgent")
        s = Regex(B + """(?:has|have|needs?)\s+to\s+be\s+done""" + E, opts).replace(s, "")
        s = Regex(B + """zavtra""" + E, opts).replace(s, "tomorrow")
        s = Regex(B + """segodnya|sjogodni""" + E, opts).replace(s, "today")
        return s
    }

    const val EN_VERBS = "call|ring|phone|buy|go|head|pick|send|write|draft|edit|finish|start|clean|tidy|vacuum|mop|pay|renew|cancel|sign|submit|print|scan|post|mail|ship|book|reserve|email|text|message|ping|meet|visit|take|get|do|read|cook|bake|prep|pack|unpack|walk|jog|run|swim|stretch|meditate|nap|shower|wash|iron|fold|hang|sort|file|organise|organize|fix|repair|replace|change|exchange|order|check|review|update|install|charge|prepare|plan|study|learn|revise|practice|practise|rehearse|work|reply|answer|ask|bring|return|drop|collect|fetch|grab|make|see|watch|listen|record|feed|water|apply|register|research|declutter|wrap|shave|brush|help|hit|swing|put|have|catch|finish|hand|give|wrap|decorate|hoover|empty|take|renew|bathe"
}
