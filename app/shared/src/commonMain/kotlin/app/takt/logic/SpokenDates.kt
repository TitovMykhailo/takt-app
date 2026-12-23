package app.takt.logic

/**
 * Dates said in words become digits the day rules already know: «двадцать третьего декабря» → «23 декабря»,
 * «першого січня» → «1 января», «December twenty third» → «December 23». A month must stand next to the word, so
 * «вторая встреча» or «second meeting» stay as said.
 */
internal object SpokenDates {
    private val opts = setOf(RegexOption.IGNORE_CASE)
    private val units = listOf(
        "перв|перш", "втор|друг", "трет", "четв[её]рт", "п['’ʼ]?ят", "шест|шост", "седьм|сьом", "восьм", "дев['’ʼ]?ят",
    )
    private val teens = listOf(
        "десят", "одиннадцат|одинадцят", "двенадцат|дванадцят", "тринадцат|тринадцят", "четырнадцат|чотирнадцят", "пятнадцат|п['’ʼ]ятнадцят",
        "шестнадцат|шістнадцят", "семнадцат|сімнадцят", "восемнадцат|вісімнадцят", "девятнадцат|дев['’ʼ]ятнадцят",
    )
    private const val ENDING = "(?:ого|его|ього|ьего|ое|ье|є|е)"
    private const val MONTH = "января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря"
    private val unitRx = units.joinToString("|")
    private val slavicRx = Regex(
        """(?<![\p{L}\d])(?:(двадцать|двадцять|тридцать|тридцять)\s+((?:$unitRx)$ENDING)|((?:двадцат|двадцят|тридцат|тридцят|${teens.joinToString("|")}|$unitRx)$ENDING))(?=\s+(?:$MONTH)(?!\p{L}))""",
        opts,
    )

    fun slavic(s: String): String = slavicRx.replace(s) { m ->
        val (tens, unit, single) = m.destructured
        val day = if (tens.isNotEmpty()) (if (tens.startsWith("дв", ignoreCase = true)) 20 else 30) + stem(units, unit) + 1
        else when {
            Regex("двадц[ая]т$ENDING", opts).matches(single) -> 20
            Regex("тридц[ая]т$ENDING", opts).matches(single) -> 30
            stem(teens, single) >= 0 -> 10 + stem(teens, single)
            else -> stem(units, single) + 1
        }
        if (day in 1..31) day.toString() else m.value
    }

    private fun stem(list: List<String>, word: String) = list.indexOfFirst { Regex("(?:$it)$ENDING", opts).matches(word) }

    private val enUnits = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth")
    private val enTeens = listOf(
        "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth",
    )
    private const val EN_MONTH = "january|february|march|april|may|june|july|august|september|october|november|december"
    private val enDay = """(?:(twenty|thirty)[\s-]+(${enUnits.joinToString("|")})|(${(enTeens + enUnits).joinToString("|")}|twentieth|thirtieth))"""
    private val enAfterRx = Regex("""\b($EN_MONTH)\s+(?:the\s+)?$enDay\b""", opts)
    private val enBeforeRx = Regex("""\b(?:the\s+)?$enDay(?=\s+(?:of\s+)?(?:$EN_MONTH)\b)""", opts)

    private fun enNumber(tens: String, unit: String, single: String): Int = when {
        tens.isNotEmpty() -> (if (tens.equals("twenty", true)) 20 else 30) + enUnits.indexOf(unit.lowercase()) + 1
        single.equals("twentieth", true) -> 20
        single.equals("thirtieth", true) -> 30
        single.lowercase() in enTeens -> 10 + enTeens.indexOf(single.lowercase())
        else -> enUnits.indexOf(single.lowercase()) + 1
    }

    fun english(s: String): String {
        val a = enAfterRx.replace(s) { m ->
            val n = enNumber(m.groupValues[2], m.groupValues[3], m.groupValues[4])
            if (n in 1..31) "${m.groupValues[1]} $n" else m.value
        }
        return enBeforeRx.replace(a) { m ->
            val n = enNumber(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            if (n in 1..31) n.toString() else m.value
        }
    }
}

/**
 * A task taken back in the same breath: «купить молоко, хотя нет, молоко не надо, купить хлеб» is only the bread. Works
 * on the phrase after self-corrections got their [mark]; the thing refused must be named in the task before the mark,
 * an unrelated «не надо» drops only itself. The day said in the dropped task stays for the ones after it.
 */
internal object TakenBack {
    private val opts = setOf(RegexOption.IGNORE_CASE)

    fun drop(s: String, mark: String, day: Regex): String {
        val rx = Regex(
            """([^,.;$mark]+?)\s*$mark\s*(?:((?:\p{L}+\s+){1,3})не\s+(?:надо|нужно|треба|потрібно)|(?:no\s*$mark|(?:no,\s*)?(?:no|skip|forget|don't\s+need))\s+((?:\p{L}+\s*){1,3}))(?=\s*(?:[,.;]|$))[\s,.;]*""",
            opts,
        )
        return rx.replace(s) { m ->
            val before = words(m.groupValues[1])
            val refused = words(m.groupValues[2] + " " + m.groupValues[3])
            // Something else refused («позвонить маме, хотя нет, хлеб не надо»): only the refusal goes, the task stays.
            if (refused.none { it in before }) return@replace m.groupValues[1] + ", "
            day.find(m.groupValues[1])?.let { it.value.trim() + " " } ?: ""
        }
    }

    /** Words without their endings, so «молока не надо» finds «молоко». */
    private fun words(s: String) = Regex("""\p{L}{3,}""").findAll(s.lowercase()).map { if (it.value.length > 4) it.value.dropLast(1) else it.value }.toSet()
}
