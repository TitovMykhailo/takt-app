package app.takt.logic

import app.takt.domain.text.tr
import app.takt.domain.contracts.CommandInterpreter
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
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate

/**
 * Rule-based Russian phrase parser, ported from prototype/source/speech.js (revision 6140ada).
 *
 * * Days («сегодня», «завтра», «в пятницу», «через 3 дня», «через неделю», «5 января») count only as whole words
 *   and apply to their fragment and every following one. «Утром / днём / вечером» alone give 9, 13 and 19 o'clock.
 * * Only an explicit time is read: «в 19», «19:00», «в семь вечера»; spoken numbers up to 23; case-insensitive.
 * * Durations: «1,5 / 1.5 часа», «1 час 30 минут», «на час», «полчаса», «полтора часа».
 * * A colour is a command only with a verb («выдели синим»), as «в … цвет», «…цветом» or a trailing «, синий».
 * * Recolouring compares whole words of titles and filters by a named time; several matches give a choice.
 */
class LocalCommandInterpreter : CommandInterpreter {
    override suspend fun interpret(request: InterpretRequest): InterpretResult = CommandParser.parse(request)
}

object CommandParser {
    private val opts = setOf(RegexOption.IGNORE_CASE)
    private const val B = """(?<![\p{L}\p{N}])"""
    private const val E = """(?![\p{L}\p{N}])"""

    private val colorRx = Regex(
        B + """(?:(покрась|пометь|выдели|сделай|отметь)\s+)?(в\s+)?(голуб|син|зел[её]н|лаймов|ж[её]лт|розов|сер|бел|оранжев|бирюзов)""" +
            """(?:ый|ой|им|ым|ем|его|яя|ую|ая|ий|ее|ое|юю)(?:\s+(цветом|цвет))?""" + E,
        opts,
    )
    private val recolorRx = Regex("""^(?:покрась|перекрась|смени цвет|измени цвет|убери цвет)(?=\s|$)""", opts)
    private val clearRx = Regex("""^убери цвет""", opts)

    private val numberWords = listOf(
        "ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять", "десять",
        "одиннадцать", "двенадцать", "тринадцать", "четырнадцать", "пятнадцать", "шестнадцать", "семнадцать",
        "восемнадцать", "девятнадцать", "двадцать", "двадцать один", "двадцать два", "двадцать три",
    )
    private val spoken = numberWords.reversed().joinToString("|") + "|две|одну"

    private const val WEEKDAYS = """понедельник|вторник|сред[ау]|четверг|пятниц[ау]|суббот[ау]|воскресенье"""
    private const val RELATIVE = """(?:сегодня|завтра|послезавтра|через)"""
    private val monthNames = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря")

    /**
     * The day of a fragment: «сегодня / завтра / послезавтра», «в пятницу», «в следующий вторник», «через 3 дня»,
     * «через неделю», «5 января», «на 25-е декабря». A weekday that is today means the next one.
     */
    private val relativeRx = Regex(
        B + """(?:(сегодня|завтра|послезавтра)|(?:в|во)\s+(?:следующ\p{L}*\s+|эт\p{L}*\s+)?($WEEKDAYS)|через\s+(?:(\d+|$spoken|пару)\s+)?(дн(?:я|ей)|день|недел[юиь])|(?:на\s+)?(\d{1,2})(?:-?(?:го|е))?\s+(${monthNames.joinToString("|")})|(на\s+следующей\s+неделе|на\s+(?:этих\s+)?выходных|в\s+(?:эти\s+)?выходные))""" + E,
        opts,
    )
    private const val DAY_TOKEN = """(?:понедельник|вторник|сред|четверг|пятниц|суббот|воскресень)\p{L}*"""
    private val dayTokenRx = Regex(DAY_TOKEN, opts)

    /** «каждый день», «по будням», «по выходным», «каждый вторник», «по вторникам и четвергам», «каждую неделю», «каждый месяц». */
    private val repeatRx = Regex(
        B + """(?:(кажд\p{L}*\s+(?:день|дня)|ежедневно)|(по\s+будн\p{L}*(?:\s+дням)?|кажд\p{L}*\s+будн\p{L}*\s+(?:день|дня))|(по\s+выходным|кажд\p{L}*\s+выходн\p{L}*)|((?:кажд\p{L}*|по)\s+$DAY_TOKEN(?:\s*(?:,|и|і|й)\s*$DAY_TOKEN)*)|(кажд\p{L}*\s+недел\p{L}*|еженедельно)|(кажд\p{L}*\s+месяц\p{L}*|ежемесячно))""" + E,
        opts,
    )

    internal fun repeatOf(m: MatchResult): Repeat {
        val g = m.groupValues
        return when {
            g[1].isNotEmpty() -> Repeat(RepeatKind.Daily)
            g[2].isNotEmpty() -> Repeat(RepeatKind.Weekdays)
            g[3].isNotEmpty() -> Repeat(RepeatKind.Weekly, listOf(6, 7))
            g[4].isNotEmpty() -> Repeat(RepeatKind.Weekly, dayTokenRx.findAll(g[4]).map { t ->
                listOf("пон", "вто", "сре", "чет", "пят", "суб", "вос").indexOf(t.value.lowercase().take(3)) + 1
            }.distinct().sorted().toList())
            g[5].isNotEmpty() -> Repeat(RepeatKind.Weekly)
            else -> Repeat(RepeatKind.Monthly)
        }
    }

    private val thisRx = Regex("""(?:^|\s)эт\p{L}*\s""", opts)

    private val partOfDayRx = Regex(B + """(утром|утра|дн[её]м|вечером|вечера|ночью|ночи)""" + E, opts)

    /** The date a [relativeRx] match names, counted from [today]. */
    internal fun dayOf(m: MatchResult, today: LocalDate): LocalDate? {
        val g = m.groupValues
        return when {
            g[1].isNotEmpty() -> Days.shift(today, when (g[1].lowercase()) { "сегодня" -> 0; "завтра" -> 1; else -> 2 })
            g[2].isNotEmpty() -> {
                val target = listOf("пон", "вто", "сре", "чет", "пят", "суб", "вос").indexOf(g[2].lowercase().take(3))
                var ahead = (target - today.dayOfWeek.ordinal + 7) % 7
                // «во вторник» said on a Tuesday is the next one; «в этот вторник» is today.
                if (ahead == 0 && !thisRx.containsMatchIn(m.value)) ahead = 7
                Days.shift(today, ahead)
            }
            g[4].isNotEmpty() -> {
                val n = when {
                    g[3].isEmpty() -> 1
                    g[3].lowercase() == "пару" -> 2
                    else -> wordsToNum(g[3]).toInt()
                }
                Days.shift(today, if (g[4].lowercase().startsWith("недел")) n * 7 else n)
            }
            g[7].isNotEmpty() ->
                if (g[7].lowercase().contains("недел")) Days.shift(Days.weekStart(today), 7)
                else Days.shift(today, maxOf(0, 5 - today.dayOfWeek.ordinal))
            else -> {
                val month = monthNames.indexOf(g[6].lowercase()) + 1
                val day = g[5].toIntOrNull() ?: return null
                val thisYear = runCatching { LocalDate(today.year, month, day) }.getOrNull() ?: return null
                if (thisYear < today) runCatching { LocalDate(today.year + 1, month, day) }.getOrNull() else thisYear
            }
        }
    }
    private val splitRx = Regex(
        """[;\n!?]+|\.(?!\d)|,?\s+(?:и|і|й|а|потом|потім|затем)\s+(?=в\s|во\s|на\s|$B$RELATIVE$E)|,\s*(?=в\s+\d|(?:в|во)\s+(?:следующ\p{L}*\s+)?(?:$WEEKDAYS)$E|$B$RELATIVE$E)""",
        opts,
    )
    private val clockRx = Regex(
        B + """(?:в\s+|(?=\d{1,2}:))(\d{1,2}|$spoken)(?:[:.](\d{2}))?(?:\s*(утра|вечера|дня|ночи))?(?=\s|$|[,.!?])""",
        opts,
    )
    private const val AMOUNT_BODY = """(\d+(?:[.,]\d+)?|%s)\s*"""
    private val amount = AMOUNT_BODY.replace("%s", spoken)
    private val minutes = amount + """мин(?:ут(?:а|ы|у)?)?"""
    private val durationRx = Regex(
        B + """(?:на\s+)?(?:(полчаса|полтора\s+часа)|(?:$amount(?:час(?:а|ов)?|ч)|на\s+час)(?:\s*$minutes)?|$minutes)""" + E,
        opts,
    )
    private val leadingJoin = Regex("""^(?:и|і|й|а|потом|потім|затем)\s+""", opts)
    /** «купить», «позвонить», «сходить», «забрать», «помыться»: an infinitive starts a new task in a list. */
    private val infinitive = Regex("""^\p{L}{3,}(?:ть|ти|чь|ться|тись|тися|чися)$""", opts)
    private val andVerb = Regex("""\s+(?:и|і|й|а|потом|потім|затем)\s+(?=(?:(?:утром|утра|дн[её]м|вечером|вечера|ночью|сегодня|завтра|потом|потім|ещё|еще|ще)\s+)?\p{L}{3,}(?:ть|ти|чь|ться|тись|тися)(?:[\s,.]|$))""", opts)
    /** A comma, but not the one inside «1,5 часа». */
    private val numberComma = Regex("""(?<!\d),|,(?!\d)""")
    private val words = Regex("""[\p{L}\p{N}:]+""")

    private fun startsWithVerb(s: String): Boolean = words.find(s)?.value?.let(infinitive::matches) ?: false

    /**
     * A brain dump into tasks: «Стоматолог в 10, купить хлеб и позвонить маме» → three. Besides the sentence
     * marks and day/time joins of [splitRx], a comma starts a new task, unless it continues a list of things
     * after a verb («купить хлеб, молоко и яйца») or names a colour («…, выдели синим»); «и» before a verb
     * («… и позвонить маме») starts one too.
     */
    /** «и» in front of a part of the day, a day, a weekday or a clock time: see [Flow.SAME]. */
    private val coordRx = Regex(
        """,?\s+(?:и|і|й)\s+(?=(?:(?:в|во|на)\s+)?(?:утром|утра|дн[её]м|дня|вечером|вечера|ночью|ночи|сегодня|завтра|послезавтра|$WEEKDAYS|понедельникам|\d{1,2}(?::\d{2})?)$E)""",
        opts,
    )
    private val repeatWordsRx = Regex("""(?i)(кажд\p{L}*|по\s+(?:понедельник|вторник|сред|четверг|пятниц|суббот|воскресен|будн|выходн)\p{L}*|ежедн\p{L}*|еженед\p{L}*)""")
    private val weekdayStartRx = Regex("""^(?:$WEEKDAYS)$E""", opts)

    /** «кроме субботы», «кроме выходных», «крім неділі»: days a repeat leaves out. */
    private val exceptRx = Regex(B + """,?\s*(?:кроме|крім|окрім|за\s+исключением)\s+((?:(?:$WEEKDAY_GEN|вівтор\p{L}*|серед\p{L}*|п['ʼ’]ятниц\p{L}*|неділ\p{L}*|выходных|будних|вихідних|будніх)(?:\s*(?:,|и|і|та)\s*)?)+)""" + E, opts)
    private const val WEEKDAY_GEN = """понедельник\p{L}*|вторник\p{L}*|сред\p{L}*|четверг\p{L}*|пятниц\p{L}*|суббот\p{L}*|воскресен\p{L}*"""

    private fun exceptDays(text: String): List<Int> {
        val t = text.lowercase()
        val out = mutableListOf<Int>()
        listOf("пон|пн", "вто|вів", "сре|сер", "чет", "пят|п['ʼ’]ят", "суб", "вос|неді").forEachIndexed { i, w -> if (Regex("""(?<!\p{L})(?:$w)""").containsMatchIn(t)) out += i + 1 }
        if (t.contains("выходн") || t.contains("вихідн")) out += listOf(6, 7)
        if (t.contains("будн")) out += (1..5)
        return out.distinct()
    }

    internal fun pieces(phrase: String): List<String> = Flow.coordinate(phrase, coordRx, repeatWordsRx, weekdayStartRx, "в").split(splitRx).flatMap { part ->
        val merged = mutableListOf<String>()
        for (chunk in part.split(numberComma).map { it.trim() }.filter { it.isNotEmpty() }) {
            val prev = merged.lastOrNull()
            val n = words.findAll(chunk).count()
            val listItem = prev != null && !chunk.startsWith(Flow.AFTER) && !aside.matches(chunk) && startsWithVerb(prev) && !startsWithVerb(chunk) && n <= 3 && clockRx.find(chunk) == null && !relativeRx.containsMatchIn(chunk)
            val colour = prev != null && colorCommand(", " + chunk)?.let { m -> m.range.first <= 3 } == true
            val except = prev != null && Regex("""^(?:кроме|крім|окрім|за\s+исключением)\s""", opts).containsMatchIn(chunk)
            if (listItem || colour || except) merged[merged.size - 1] = prev + ", " + chunk else merged += chunk
        }
        merged.flatMap { m -> m.split(andVerb).mapIndexed { i, x -> if (i > 0) Flow.WITH + " " + x else x } }
            .flatMap { p -> Flow.verbs(p).mapIndexed { i, x -> if (i > 0) Flow.WITH + " " + x else x } }
            .flatMap(::runOn)
            .map { p ->
                // The join marks stay in front, the fillers after them go.
                val t = p.trim()
                val mark = Regex("""^[${Flow.AFTER}${Flow.WITH}${Flow.SAME}\s]+""").find(t)?.value?.replace(" ", "") ?: ""
                (if (mark.isEmpty()) "" else "$mark ") + filler.replace(t.removePrefix(mark).trimStart(' ', Flow.AFTER.first(), Flow.WITH.first(), Flow.SAME.first()), "")
            }
            .filter { it.isNotBlank() && !aside.matches(it.trim()) && it.trim(' ', Flow.AFTER.first(), Flow.WITH.first(), Flow.SAME.first()).isNotBlank() }
    }

    /**
     * Speech without pauses: «позвонить маме позвонить папе» (the same verb again) and «в 10 планёрка в 12 обед»
     * (a second time with words on both sides) are two tasks.
     */
    private fun runOn(piece: String): List<String> {
        val ws = words.findAll(piece).toList()
        val first = ws.firstOrNull()?.value?.lowercase()
        if (first != null && infinitive.matches(first)) {
            ws.drop(2).firstOrNull { it.value.lowercase() == first }?.let { w ->
                return listOf(piece.substring(0, w.range.first)) + runOn(piece.substring(w.range.first))
            }
        }
        val clocks = clockRx.findAll(piece).toList()
        if (clocks.size >= 2) {
            val second = clocks[1]
            val before = piece.substring(0, second.range.first)
            val after = piece.substring(second.range.last + 1)
            val titled = { t: String -> words.findAll(clockRx.replace(t, " ")).any { it.value.first().isLetter() && it.value.length > 2 } }
            if (titled(before) && titled(after)) return listOf(before) + runOn(piece.substring(second.range.first))
        }
        return listOf(piece)
    }

    /** Speech fillers before a task: «так», «ну», «надо», «ещё», «у меня»… */
    private val filler = Regex("""^(?:(?:так|ну|вот|это самое|это|це|оце|ось|короче|коротше|значит|отже|ладно|а|и|і|ещё|еще|ще|також|также|также ещё|потом|потім|затем|мне|мені|у меня|у мене|я|ой|э+|е{2,}|эм+|м{2,}|э-э|типа|в общем|слушай|блин|кстати|сначала|сперва|для начала|спочатку|спершу|в конце|напоследок)[\s,]+)*(?:(?:надо|нужно|треба|потрібно|не забыть|не забути|хочу|бы|надо бы|нужно бы|пора)\s+)*(?:где-то\s+|десь\s+)?""", opts)
    /** Asides that are no task: «я забыл», «так», «вроде всё». */
    private val aside = Regex("""^(?:(?:а|и|ещё|еще|я|вроде|кажется|ну|так|вот|всё|все|это|ой|ах|эх|э+|хм+|ще|це|где-то|десь|примерно|приблизно|около|самое)\s*)*(?:забыл\p{L}*|забув\p{L}*|забула|всё|все|так|ну|вот|короче|коротше|значит|отже|загалом|в общем|типа|кстати|до речі)?[.!?]*$""", opts)
    private val leadingVerb = Regex("""^(?:добавь|поставь|запланируй|создай|напомни|нагадай|запиши|занеси|внеси|додай|постав|запиши)(?:\s+мне|\s+мені)?\s+""", opts)
    private val spaces = Regex("""\s+""")

    private fun wordsToNum(s: String): Double {
        val w = s.lowercase()
        if (w == "две") return 2.0
        if (w == "одну") return 1.0
        return if (w.first().isDigit()) w.replace(',', '.').toDouble() else numberWords.indexOf(w).toDouble()
    }

    private fun without(s: String, m: MatchResult?): String =
        if (m == null) s else s.substring(0, m.range.first) + " " + s.substring(m.range.last + 1)

    /** The last colour phrase that is really a command (see class doc), or null. */
    internal fun colorCommand(s: String): MatchResult? {
        val update = recolorRx.containsMatchIn(s)
        var found: MatchResult? = null
        for (m in colorRx.findAll(s)) {
            val after = s.substring(m.range.last + 1)
            val before = s.substring(0, m.range.first)
            val trailing = Regex("""^[.!?\s]*$""").matches(after) && Regex(""",\s*$""").containsMatchIn(before)
            val verb = m.groupValues[1].isNotEmpty()
            val into = m.groupValues[2].isNotEmpty()
            val word = m.groupValues[4].lowercase()
            if (update || verb || (into && word.isNotEmpty()) || word == "цветом" || trailing) found = m
        }
        return found
    }

    internal fun whichColor(m: MatchResult?): EventColor {
        if (m == null) return EventColor.Gray
        return when (m.groupValues[3].lowercase().replace('ё', 'е')) {
            "голуб", "син" -> EventColor.Sky
            "зелен", "лаймов" -> EventColor.Lime
            "желт" -> EventColor.Yellow
            "розов" -> EventColor.Pink
            "оранжев" -> EventColor.Orange
            "бирюзов" -> EventColor.Aqua
            else -> EventColor.Gray
        }
    }

    internal data class Clock(val text: String, val start: Int?, val part: DayPart? = null, val choices: List<Int> = emptyList(), val other: Int? = null)

    internal fun speechTime(s: String): Clock {
        val m = clockRx.find(s)
        if (m == null) {
            // «вечером» alone: a part of the day, not a clock time; its usual time is only a suggestion.
            val p = partOfDayRx.find(s) ?: return Clock(s, null)
            val part = when (p.value.lowercase().take(3)) { "утр" -> DayPart.Morning; "дне", "днё" -> DayPart.Afternoon; "веч" -> DayPart.Evening; else -> DayPart.Night }
            return Clock(without(s, p), part.usual, part)
        }
        var h = wordsToNum(m.groupValues[1]).toInt()
        val mm = m.groupValues[2].ifEmpty { "0" }.toInt()
        var rest = without(s, m)
        // «в 7 вечером»: the part of the day said after the hour in another form.
        val part = m.groupValues[3].lowercase().ifEmpty {
            partOfDayRx.find(rest)?.let { p -> rest = without(rest, p); p.value.lowercase() } ?: ""
        }
        if ((part.startsWith("веч") || part.startsWith("дн") || part == "дня") && h < 12) h += 12
        if (part.startsWith("ноч") && h == 12) h = 0
        if (h !in 0..23 || mm !in 0..59) return Clock(rest, null)
        // «в 3 созвон», «в половине седьмого позвонить»: see [Halves.guess]; «в 07:30» with a zero is the morning.
        if (part.isEmpty() && !m.groupValues[1].startsWith("0")) {
            val g = Halves.guess(h, mm, s)
            return Clock(rest, g.start, choices = g.choices, other = g.other)
        }
        return Clock(rest, h * 60 + mm)
    }

    /** Words of a title without short Russian endings, padded with spaces, so «йогу» matches «Йога». */
    internal fun titleWords(s: String): String {
        val stemmed = Regex("[а-яё]+").replace(s.lowercase()) { r ->
            val w = r.value
            if (w.length > 3) w.replace(Regex("(ой|[аяуюыие])$"), "") else w
        }
        return " " + Regex("""[^\p{L}\p{N}]+""").replace(stemmed, " ").trim() + " "
    }

    private fun capitalize(s: String) = s.replaceFirstChar { it.uppercase() }

    // ---------- changing an existing event by voice ----------

    private val leadRx = Regex("""^(?:надо|нужно|треба|давай|пожалуйста|будь\s+ласка)\s+""", opts)
    private const val EDIT_VERBS = """перенеси|перенести|перемести|переместить|передвинь|передвинуть|сдвинь|сдвинуть|удали|удалить|убери|убрать|отмени|отменить|переименуй|переименовать"""
    /** «встречу с заказчиком перенеси на 14» — the object before the verb (at least one word, the verb not at the start). */
    private val objectFirstRx = Regex("""^(?!(?:$EDIT_VERBS)(?![\p{L}]))(.+?)\s+(перенеси|перенести|перемести|переместить|передвинь|передвинуть|сдвинь|сдвинуть)(\s+на\s+.+)$|^(?!(?:$EDIT_VERBS)(?![\p{L}]))(.+?)\s+(удали|удалить|убери|убрать|отмени|отменить)()$""", opts)
    private val infinitiveRx = Regex("""^(перенести|переместить|передвинуть|сдвинуть|удалить|убрать|отменить|переименовать)(\s+.+)$""", opts)
    private fun verbNorm(v: String): String = when (v.lowercase()) {
        "перенести" -> "перенеси"; "переместить" -> "перемести"; "передвинуть" -> "передвинь"; "сдвинуть" -> "сдвинь"
        "удалить" -> "удали"; "убрать" -> "убери"; "отменить" -> "отмени"; "переименовать" -> "переименуй"; else -> v.lowercase()
    }
    private val moveRx = Regex("""^(?:перенеси|перемести|передвинь)\s+(.+?)\s+на\s+(.+)$""", opts)
    private val shiftRx = Regex("""^(?:сдвинь|подвинь|отодвинь)\s+(.+?)\s+(на\s+.+?)(?:\s+(позже|раньше|вперёд|вперед|назад))?$""", opts)
    private val renameRx = Regex("""^переименуй\s+(.+?)\s+(?:в|на)\s+(.+)$""", opts)
    private val doneRx = Regex("""^(?:отметь|пометь)\s+(.+?)\s+(?:как\s+)?(?:сделанн|выполненн|готов)\p{L}*$""", opts)
    private val deleteRx = Regex("""^(?:удали|убери|отмени|вычеркни)\s+(.+)$""", opts)
    private val weekdayAfterNa = Regex("""^(?=(?:следующ\p{L}*\s+)?(?:$WEEKDAYS)$E)""", opts)
    private val bareNumber = Regex("""^(?:\d|(?:$spoken)$E)""", opts)

    /** Minutes of a [durationRx] match. */
    private fun minutesOf(m: MatchResult): Int {
        val special = m.groupValues[1]
        val h = m.groupValues[2]
        val extra = m.groupValues[3]
        val min = m.groupValues[4]
        return when {
            special.isNotEmpty() -> if (special.lowercase().contains("полчаса")) 30 else 90
            min.isNotEmpty() -> wordsToNum(min).toInt()
            else -> kotlin.math.round(wordsToNum(h.ifEmpty { "1" }) * 60).toInt() + (if (extra.isNotEmpty()) wordsToNum(extra).toInt() else 0)
        }
    }

    /** Events a description like «зарядку», «созвон в 15», «обед завтра» points to; upcoming ones first. */
    private fun targets(text: String, r: InterpretRequest): List<EventSummary> {
        var date: LocalDate? = null
        val noDay = relativeRx.replace(text) { m -> date = dayOf(m, r.today); " " }
        val t = speechTime(noDay)
        val words = titleWords(t.text)
        if (words.isBlank()) return emptyList()
        val found = r.existing.filter { x ->
            words.contains(titleWords(x.title)) || titleWords(x.title).contains(words)
        }.filter { x -> (date == null || x.date == date) && (t.start == null || x.startMinute == t.start) }
        val ahead = found.filter { it.date >= r.today }
        return (ahead.ifEmpty { found }).sortedWith(compareBy({ it.date }, { it.startMinute ?: -1 }))
    }

    private fun edited(r: InterpretRequest, ids: List<EventSummary>, change: (List<String>) -> EditChange): InterpretResult {
        if (ids.isEmpty()) return none(tr("Не нашёл такое дело. Проверь название и дату."))
        return InterpretResult(
            action = InterpretAction.Edit,
            edit = change(ids.map(EventSummary::id)),
            clarifications = if (ids.size > 1) listOf(tr("Уточни, какое дело изменить.")) else emptyList(),
        )
    }

    /** «Перенеси зарядку на 10», «сдвинь обед на час позже», «переименуй созвон в планёрку», «удали йогу». */
    internal fun editCommand(clean: String, r: InterpretRequest): InterpretResult? {
        val x = clean.trimEnd('.', '!', '?', ' ')
        // People put the verb anywhere: «встречу с заказчиком перенеси на два часа дня», «зарядку удали», «надо перенести
        // обед на час». Read that order as the command only when it names an event that exists; otherwise the phrase
        // stays what it was («купить продукты и убрать квартиру» is two tasks, not a deletion).
        val lead = x.replace(leadRx, "")
        val turned = objectFirstRx.find(lead)?.let { m ->
            val g = m.groupValues
            if (g[1].isNotEmpty()) verbNorm(g[2]) + " " + g[1] + g[3] else verbNorm(g[5]) + " " + g[4]
        }
            ?: infinitiveRx.find(lead)?.let { m -> verbNorm(m.groupValues[1]) + m.groupValues[2] }
        if (turned != null && turned != x) editOn(turned, r)?.takeIf { it.action == InterpretAction.Edit }?.let { return it }
        return editOn(x, r)
    }

    private fun editOn(s: String, r: InterpretRequest): InterpretResult? {
        moveRx.find(s)?.let { m ->
            var dest = weekdayAfterNa.replaceFirst(m.groupValues[2].trim(), "в ")
            var date: LocalDate? = null
            dest = relativeRx.replace(dest) { d -> date = dayOf(d, r.today); " " }.trim()
            if (bareNumber.containsMatchIn(dest)) dest = "в $dest"
            val start = speechTime(dest).start
            if (date == null && start == null) return none(tr("Скажи, на когда перенести: «Перенеси зарядку на завтра в 10»."))
            return edited(r, targets(m.groupValues[1], r)) { ids -> EditChange(ids, EditKind.Move, date = date, startMinute = start) }
        }
        shiftRx.find(s)?.let { m ->
            val d = durationRx.find(m.groupValues[2]) ?: return none(tr("Скажи, на сколько сдвинуть: «Сдвинь обед на час позже»."))
            val sign = if (m.groupValues[3].lowercase() in setOf("раньше", "назад")) -1 else 1
            return edited(r, targets(m.groupValues[1], r)) { ids -> EditChange(ids, EditKind.Shift, shiftMin = sign * minutesOf(d)) }
        }
        renameRx.find(s)?.let { m ->
            val title = capitalize(m.groupValues[2].trim())
            return edited(r, targets(m.groupValues[1], r)) { ids -> EditChange(ids, EditKind.Rename, title = title) }
        }
        doneRx.find(s)?.let { m -> return edited(r, targets(m.groupValues[1], r)) { ids -> EditChange(ids, EditKind.Done) } }
        deleteRx.find(s)?.let { m -> return edited(r, targets(m.groupValues[1], r)) { ids -> EditChange(ids, EditKind.Delete) } }
        return null
    }


    private object Ru2 { fun pad(n: Int) = n.toString().padStart(2, '0') }
    private val rangeRx = Regex(B + """с\s+(\d{1,2})(?::(\d{2}))?\s+до\s+(\d{1,2})(?::(\d{2}))?""" + E, opts)
    private fun clockMinutes(h: String, m: String): Int {
        var hour = h.toInt()
        if (hour in 1..5 && !h.startsWith("0")) hour += 12
        return hour * 60 + (m.toIntOrNull() ?: 0)
    }
    private val inRx by lazy { Regex(B + """через\s+((?:\d+(?:[.,]\d+)?|$spoken|пару)?\s*(?:час(?:а|ов)?|мин(?:ут(?:у|ы)?)?)|полчаса|полтора\s+часа)""" + E, opts) }

    /** Marks a spoken self-correction inside a task: «хотя нет», «ой», «точнее». */
    private const val CORRECTION = "\u27F2"
    private val correctionRx = Regex(
        """\s*(?:,\s*(?:нет|ні|ой|стоп|не-не|нет-нет|ні-ні)(?=[\s,])|,?\s*$B(?:хотя\s+нет|хоча\s+ні|ой\s+нет|точнее|точніше|вернее|вірніше|то\s+есть|тобто|в\s+смысле|а\s+нет|а\s+ні)$E)[\s,]*(?:(?:лучше|краще|давай|пусть|хай)\s+)?""",
        opts,
    )
    private val ordinals = listOf("первого", "второго", "третьего", "четв[её]ртого", "пятого", "шестого", "седьмого", "восьмого", "девятого", "десятого", "одиннадцатого", "двенадцатого")
    private val ordinalRx = ordinals.joinToString("|")
    private fun ordinal(w: String) = ordinals.indexOfFirst { Regex(it, opts).matches(w) } + 1
    /** «в половине третьего», «пол восьмого», «полвосьмого», «в четверть десятого». */
    private val halfRx = Regex(B + """(?:в\s+)?(?:(половин[еау]\s+|пол\s*-?\s*)|(четверть)\s+)($ordinalRx)""" + E, opts)
    /** «без четверти девять», «без десяти восемь». */
    private val toHourRx = Regex(B + """(?:в\s+)?без\s+(четверти|пятнадцати|двадцати\s+пяти|пяти|десяти|двадцати)\s+(\d{1,2}|$spoken)""" + E, opts)
    /** «в полдень», «к полудню», «в полночь»: 12:00 and 0:00 (a midnight already behind is asked about, see [Halves]). */
    private val noonRx = Regex(B + """(?:(в|к|до)\s+)?(полдень|полудн[юя]|полночь|полуноч[иь])""" + E, opts)
    /** «с двух до четырёх»: genitive hours of a range. */
    private val everyPartRx = Regex(B + """(?:кажд\p{L}*\s+(утр\p{L}*|вечер\p{L}*|ранк\p{L}*|вечор\p{L}*)|по\s+(утрам|вечерам))""" + E, opts)
    private val dayOfMonthRx = Regex(B + """(\d{1,2})(?:-?го|-?е)?\s+числа((?:\s+кажд\p{L}*\s+месяц\p{L}*)?)""" + E, opts)
    /** «в три часа», «в 3 часа дня», «в 11 часов»: a clock, not a length («уложиться в три часа» is a length). */
    private val atHoursRx by lazy { Regex("""(?<!уложиться\s)""" + B + """в\s+(\d{1,2}|$spoken)\s+час(?:а|ов)(?!\s+\S+\s+мин)""" + E, opts) }
    private val oneOClockRx = Regex(B + """в\s+час(?=\s+(?:дня|ночи)|\s*$|\s*[,.]|\s+(?!\p{L}))""" + E, opts)
    private val genitiveHours = listOf("часу|одного", "двух", "тр[её]х", "четыр[её]х", "пяти", "шести", "семи", "восьми", "девяти", "десяти", "одиннадцати", "двенадцати")
    private val fromHourRx by lazy { Regex(B + """(?:с|з)\s+(\d{1,2}|${genitiveHours.joinToString("|")})(?!\s*(?:[:.]\d|до|по|-|–|\p{L}*\s+до))""" + E, opts) }
    private val wordRangeRx = Regex(B + """с\s+(${genitiveHours.joinToString("|")})\s+до\s+(${genitiveHours.joinToString("|")})""" + E, opts)
    /** «в восемнадцать тридцать», «в семь пятнадцать». */
    private val hourMinRx = Regex(B + """в\s+(\d{1,2}|$spoken)\s+(ноль\s+ноль|пятнадцать|тридцать|сорок\s+пять|сорок|двадцать|десять|пятьдесят|ноль\s+пять)(?!\s+мин)""" + E, opts)
    private val fuzzyParts = listOf(
        Regex(B + """(?:с\s+утра\s+пораньше|с\s+самого\s+утра|рано\s+утром|рано\s+вранці|с\s+утра|утречком|с\s+утреца|з\s+самого\s+ранку)""" + E, opts) to "утром",
        Regex(B + """(?:ближе\s+к\s+вечеру|ближче\s+до\s+вечера|под\s+вечер|під\s+вечір|надвечір|вечерком|после\s+работы|після\s+роботи)""" + E, opts) to "вечером",
        Regex(B + """(?:в\s+обед|в\s+обід|на\s+обід|в\s+обеденный\s+перерыв|в\s+обідню\s+перерву)""" + E, opts) to "в 13:00",
        Regex(B + """(?:после\s+обеда|після\s+обіду)""" + E, opts) to "днём",
        Regex(B + """(?:поздно\s+вечером|пізно\s+ввечері|перед\s+сном)""" + E, opts) to "ночью",
    )
    /** «, если будет время,»: the task is optional. */
    private val optionalRx = Regex(""",?\s*$B(?:если\s+(?:будет|останется)\s+время|если\s+успею|по\s+возможности|когда\s+будет\s+время|если\s+получится|при\s+случае|якщо\s+(?:буде|залишиться)\s+час|якщо\s+встигну|за\s+можливості|коли\s+буде\s+час|якщо\s+вийде|не\s*обязательно|необов['ʼ’]?язково)$E[\s,]*""", opts)
    private val importantRx = Regex(B + """(?:очень\s+|дуже\s+)?(?:срочно|терміново|важно|важливо|обязательно|обов'язково|в\s+первую\s+очередь|в\s+першу\s+чергу|первым\s+делом)$E[:!,]?""", opts)
    private val afterRx = Regex("""^(?:сразу\s+|одразу\s+)?(?:после|після)\s+(?:него|неё|нее|этого|того|них|нього|неї|цього)$E[\s,]*""", opts)
    private val avoidRx = Regex(""",?\s*$B(?:только\s+не|тільки\s+не|но\s+не|але\s+не|кроме|крім)\s+(?:(?:в|во)\s+)?($DAY_TOKEN)""", opts)
    private const val BY_DAY = """понедельник[ау]?|вторник[ау]?|сред[ыеу]|четверг[ау]?|пятниц[ыеу]|суббот[ыеу]|воскресень[яюе]"""
    private val byDayRx = Regex(
        B + """(?:до|к)\s+(?:($BY_DAY)|(завтра|завтрашнему\s+дню|послезавтра)|(концу\s+недели|конца\s+недели|выходным|выходных)|(\d{1,2})(?:-?(?:го|му|е))?\s+(${monthNames.joinToString("|")})|(\d{1,2})(?:-?(?:го|е))?\s+числа)""" + E,
        opts,
    )
    private val byTimeRx = Regex("""(?<!\d\s)(?<!\d:\d\d\s)""" + B + """(?:(?:до|к)\s+(?:(обеда|обеду)|(вечера|вечеру|конца\s+дня)|(утра))|до\s+(\d{1,2})(?::(\d{2}))?(?:\s*(утра|вечера|дня))?(?!\s*(?:${monthNames.joinToString("|")})))""" + E, opts)
    private val datives = listOf("одному", "двум", "тр[её]м", "четыр[её]м", "пяти", "шести", "семи", "восьми", "девяти", "десяти", "одиннадцати", "двенадцати")
    /** «к десяти к нотариусу», «к 9 на работу»: the time of the visit, not a deadline. */
    private val byHourRx = Regex(B + """к\s+(\d{1,2}(?::\d{2})?|${datives.joinToString("|")})(?=\s+\p{L})(?!\s+(?:${monthNames.joinToString("|")}|утра|вечера|дня))""" + E, opts)
    /** «часов в пять», «где-то в 8», «около 10»: an approximate time is still the time. */
    private val approxRx = Regex(B + """(?:часов|часиков|часика|где-то|примерно|приблизно|десь|годині|около)\s+(?=(?:в|о|об)\s|\d)""", opts)
    private val partComma = Regex(B + """(утром|дн[её]м|вечером|ночью|утра|вечера|ночи)\s*,\s*(?=(?:в|о|об)\s)""", opts)
    private val digitsMinRx = Regex(B + """в\s+(\d{1,2})\s+(\d{2})(?!\s*мин)""" + E, opts)
    private val trailingHour = Regex("""(?<=\s)(час|часик)\s*$""", opts)
    private val trailingJoin = Regex("""\s+(?:и|і|й|а|или|або|но|ещё|еще|ще|потом|потім|затем)$""", opts)
    /** «про встречу» → «Встреча», «на уборку» → «Уборка», «в спортзал» → «Спортзал». */
    private val toPrep = Regex("""^(?:(?:не\s+забудь\p{L}*|напомни\p{L}*|нагадай\p{L}*)(?:\s+мне|\s+мені)?\s+(?:про|о|об)\s+|(?:найти|найди|знайти|знайди|выдели\p{L}*|виділи\p{L}*|выкроить|викроїти|забронир\p{L}*|заблокир\p{L}*)\s+(?:(?:время|окно|слот)\s+)?на\s+|(?:про|об)\s+|(?:в|во|у|на)\s+(?=\p{L}+$))""", opts)

    private fun nominative(title: String): String {
        val m = toPrep.find(title) ?: return title
        val rest = title.substring(m.range.last + 1)
        val w = words.find(rest) ?: return rest
        val word = w.value
        val fixed = when {
            word.length > 3 && word.endsWith("у") && !infinitive.matches(word) -> word.dropLast(1) + "а"
            word.length > 3 && word.endsWith("ю") -> word.dropLast(1) + "я"
            else -> word
        }
        return rest.replaceRange(w.range, fixed)
    }

    private fun weekdayIndex(w: String) = listOf("пон", "вто", "сре", "чет", "пят", "суб", "вос").indexOf(w.lowercase().take(3))

    private fun deadlineDay(m: MatchResult, today: LocalDate): LocalDate? {
        val g = m.groupValues
        return when {
            g[1].isNotEmpty() -> {
                var ahead = (weekdayIndex(g[1]) - today.dayOfWeek.ordinal + 7) % 7
                if (ahead == 0) ahead = 7
                Days.shift(today, ahead)
            }
            g[2].isNotEmpty() -> Days.shift(today, if (g[2].lowercase().startsWith("после")) 2 else 1)
            g[3].isNotEmpty() -> Days.shift(today, if (g[3].lowercase().contains("недел")) 6 - today.dayOfWeek.ordinal else maxOf(0, 5 - today.dayOfWeek.ordinal))
            // «до 25 числа»: that day of this month, or of the next one if it has passed.
            g[6].isNotEmpty() -> {
                val day = g[6].toInt()
                val here = runCatching { LocalDate(today.year, today.month, day) }.getOrNull()
                if (here != null && here >= today) here
                else { val next = Days.shift(LocalDate(today.year, today.month, 1), 32); runCatching { LocalDate(next.year, next.month, day) }.getOrNull() }
            }
            else -> {
                val month = monthNames.indexOf(g[5].lowercase()) + 1
                val day = g[4].toIntOrNull() ?: return null
                val thisYear = runCatching { LocalDate(today.year, month, day) }.getOrNull() ?: return null
                if (thisYear < today) runCatching { LocalDate(today.year + 1, month, day) }.getOrNull() else thisYear
            }
        }
    }

    private fun deadlineTime(m: MatchResult): Int? {
        val g = m.groupValues
        return when {
            g[1].isNotEmpty() -> 13 * 60
            g[2].isNotEmpty() -> 18 * 60
            g[3].isNotEmpty() -> 12 * 60
            else -> {
                var h = g[4].toIntOrNull() ?: return null
                val mm = g[5].ifEmpty { "0" }.toInt()
                val part = g[6].lowercase()
                if ((part.startsWith("веч") || part == "дня" || (part.isEmpty() && h in 1..7)) && h < 12) h += 12
                if (h in 0..24 && mm in 0..59) minOf(h * 60 + mm, 1440) else null
            }
        }
    }

    /**
     * The whole phrase before it is cut into tasks: spoken times become digits («в половине третьего» → «в 2:30»),
     * vague parts of the day become the usual ones («вечерком» → «вечером»), self-corrections get a mark that
     * [parse] resolves, and «только не во вторник» goes to [avoid].
     */
    internal fun prepare(phrase: String, avoid: MutableSet<Int> = mutableSetOf(), now: Int? = null, today: LocalDate? = null): String {
        var s = SpokenDates.slavic(Flow.ru(phrase))
        // «каждое утро», «по вечерам»: every day, in that part of the day.
        s = everyPartRx.replace(s) { m -> " каждый день " + if ((m.groupValues[1] + m.groupValues[2]).lowercase().let { it.startsWith("утр") || it.startsWith("ранк") }) "утром " else "вечером " }
        // «10 числа (каждого месяца)»: that day of this month, or of the next one when it has passed.
        if (today != null) s = dayOfMonthRx.replace(s) { m ->
            val d = m.groupValues[1].toInt()
            if (d !in 1..31) return@replace m.value
            val month = if (d >= today.day) today.month.ordinal else (today.month.ordinal + 1) % 12
            " $d ${monthNames[month]} " + m.groupValues[2]
        }
        s = noonRx.replace(s) { m ->
            val midnight = m.groupValues[2].lowercase().startsWith("полноч") || m.groupValues[2].lowercase().startsWith("полуноч")
            val at = if (midnight) "0:00" else "12:00"
            when (m.groupValues[1].lowercase()) { "до" -> "до $at"; "к" -> "к $at"; else -> "в $at" }
        }
        s = wordRangeRx.replace(s) { m ->
            fun hour(w: String) = genitiveHours.indexOfFirst { Regex(it, opts).matches(w) } + 1
            "с ${hour(m.groupValues[1])} до ${hour(m.groupValues[2])}"
        }
        // «с 10 до 12»: a start and a length.
        s = rangeRx.replace(s) { m ->
            val a = clockMinutes(m.groupValues[1], m.groupValues[2]); val b = clockMinutes(m.groupValues[3], m.groupValues[4])
            val len = (b - a).let { if (it <= 0) it + 720 else it }
            "в ${a / 60}:${Ru2.pad(a % 60)} на $len минут"
        }
        // «с восьми», «з 8» without «до»: the start. «в час» is one o'clock (the day decides which).
        s = fromHourRx.replace(s) { m ->
            val w = m.groupValues[1]
            val h = w.toIntOrNull() ?: (genitiveHours.indexOfFirst { Regex(it, opts).matches(w) } + 1)
            " в $h "
        }
        s = oneOClockRx.replace(s, " в 1 ")
        s = atHoursRx.replace(s) { m -> "в ${m.groupValues[1]}" }
        // «через 2 часа», «через полчаса»: from now, on a 5-minute step.
        if (now != null) s = inRx.replace(s) { m ->
            val x = m.groupValues[1]
            val add = durationRx.find(x)?.let(::minutesOf) ?: if (x.lowercase().startsWith("пару")) 120 else if (x.lowercase().startsWith("мин")) 1 else 60
            val at = ((now + add + 4) / 5 * 5).coerceAtMost(23 * 60 + 55)
            "в ${at / 60}:${Ru2.pad(at % 60)}"
        }
        s = halfRx.replace(s) { m ->
            val h = (ordinal(m.groupValues[3]) - 1).let { if (it == 0) 12 else it }
            if (m.groupValues[2].isNotEmpty()) "в $h:15" else "в $h:30"
        }
        s = toHourRx.replace(s) { m ->
            val h = wordsToNum(m.groupValues[2]).toInt()
            val minus = when (m.groupValues[1].lowercase().replace(Regex("""\s+"""), " ")) { "четверти", "пятнадцати" -> 15; "пяти" -> 5; "десяти" -> 10; "двадцати пяти" -> 25; else -> 20 }
            val prev = if (h <= 1) 12 else h - 1
            "в $prev:${(60 - minus).toString().padStart(2, '0')}"
        }
        s = hourMinRx.replace(s) { m ->
            val h = wordsToNum(m.groupValues[1]).toInt()
            val words = m.groupValues[2].lowercase().split(Regex("""\s+"""))
            val mm = if (words.first() == "ноль") (if (words.last() == "пять") 5 else 0) else words.sumOf { numberWords.indexOf(it).takeIf { i -> i >= 0 } ?: (if (it == "сорок") 40 else if (it == "пятьдесят") 50 else if (it == "тридцать") 30 else 0) }
            "в $h:${mm.toString().padStart(2, '0')}"
        }
        for ((rx, to) in fuzzyParts) s = rx.replace(s, to)
        s = approxRx.replace(s, "")
        s = partComma.replace(s) { m -> m.groupValues[1] + " " }
        s = digitsMinRx.replace(s) { m -> "в ${m.groupValues[1]}:${m.groupValues[2]}" }
        s = byHourRx.replace(s) { m ->
            val v = m.groupValues[1]
            val i = datives.indexOfFirst { Regex(it, opts).matches(v) }
            "в " + (if (i >= 0) (i + 1).toString() else v)
        }
        s = avoidRx.replace(s) { m -> avoid += weekdayIndex(m.groupValues[1]) + 1; " " }
        // The comma after «если успею,» still ends the task («…, в четверг маникюр» is another one).
        s = optionalRx.replace(s) { m -> (if (m.value.trimStart().startsWith(",")) ", " else " ") + "если будет время" + (if (m.value.trimEnd().endsWith(",")) ", " else " ") }
        s = correctionRx.replace(s) { " $CORRECTION " }
        return TakenBack.drop(s, CORRECTION, relativeRx)
    }

    fun parse(request: InterpretRequest): InterpretResult {
        // «Я задерживаюсь на час», «отмена», «алло»: not tasks.
        Intents.detect(request.phrase)?.let { return it }
        // A phrase in Latin letters goes to the English rules, whatever the interface language.
        if (EnglishParser.handles(request.phrase)) return EnglishParser.parse(request)
        // Ukrainian: the words the rules act on become Russian; titles stay as said.
        val heard = request.copy(phrase = Flow.asr(request.phrase))
        val r = if (app.takt.domain.text.Lang.uk || Ukrainian.looksUkrainian(heard.phrase)) heard.copy(phrase = Ukrainian.normalize(heard.phrase)) else heard
        var baseDay: LocalDate = r.selectedDay
        fun removeDay(s: String): String = relativeRx.replace(s) { m ->
            dayOf(m, r.today)?.let { baseDay = it }
            " "
        }

        val clean = spaces.replace(r.phrase.trim(), " ")
        if (clean.isEmpty()) return none(tr("Скажи или напиши, что нужно сделать."))

        if (recolorRx.containsMatchIn(clean)) {
            val dated = relativeRx.containsMatchIn(clean)
            val cmd = colorCommand(clean)
            val clear = clearRx.containsMatchIn(clean)
            val target = if (clear) clean else without(clean, cmd)
            val t = speechTime(removeDay(recolorRx.replaceFirst(target, "")))
            val words = titleWords(t.text)
            val candidates = r.existing.filter { x ->
                words.contains(titleWords(x.title)) && (!dated || x.date == baseDay) && (t.start == null || x.startMinute == t.start)
            }
            if (candidates.isEmpty()) return none(tr("Не нашёл такое дело. Проверь название и дату."))
            if (cmd == null && !clear) return none(tr("Назови цвет, например «Покрась йогу в розовый»."))
            val color = if (clear) EventColor.Gray else whichColor(cmd)
            return InterpretResult(
                action = InterpretAction.Recolor,
                recolor = RecolorChange(candidates.map(EventSummary::id), color),
                clarifications = if (candidates.size > 1) listOf(tr("Уточни, какое дело изменить.")) else emptyList(),
            )
        }

        editCommand(clean, r)?.let { return it }

        var dayNamed = false
        var lastPart: DayPart? = null
        val avoid = mutableSetOf<Int>()
        val said = prepare(r.phrase, avoid, r.nowMinute, r.today)

        /** One task said in [v]; [baseDay] and [dayNamed] carry on to the tasks after it. */
        fun build(v: String): EventDraft {
            var t0 = v.trim()
            var after = false
            var with = false
            while (t0.startsWith(Flow.AFTER) || t0.startsWith(Flow.WITH) || t0.startsWith(Flow.SAME)) {
                if (t0.startsWith(Flow.AFTER)) after = true else if (t0.startsWith(Flow.WITH)) with = true
                t0 = t0.drop(1).trimStart()
            }
            var s = spaces.replace(leadingJoin.replaceFirst(t0, ""), " ")
            afterRx.find(s)?.let { after = true; s = without(s, it) }
            var optional = false
            optionalRx.find(s)?.let { optional = true; s = without(s, it) }
            var important = false
            importantRx.find(s)?.let { important = true; s = without(s, it) }
            // A deadline first: «до завтра» or «до 18:00» is not the day or the time of the task.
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
            var repeat = rm?.let(::repeatOf)
            s = without(s, rm)
            // «каждый день, кроме субботы», «кроме выходных»: the days left out of the repeat.
            val exceptMatch = exceptRx.find(s)
            // «кроме субботы» said anywhere in the phrase is already in [avoid]; «кроме выходных» is read here.
            run {
                val m = exceptMatch
                val out = ((m?.let { exceptDays(it.groupValues[1]) } ?: emptyList()) + avoid).distinct()
                if (repeat != null && out.isNotEmpty()) {
                    val base = when (repeat!!.kind) {
                        RepeatKind.Daily -> (1..7).toList()
                        RepeatKind.Weekdays -> (1..5).toList()
                        RepeatKind.Weekly -> repeat!!.days.ifEmpty { listOf(r.selectedDay.dayOfWeek.ordinal + 1) }
                        RepeatKind.Monthly -> emptyList()
                    }
                    val left = base - out.toSet()
                    if (base.isNotEmpty() && left.isNotEmpty()) {
                        repeat = if (left == (1..5).toList()) Repeat(RepeatKind.Weekdays) else Repeat(RepeatKind.Weekly, left)
                        if (m != null) s = without(s, m)
                    }
                }
            }
            if (relativeRx.containsMatchIn(s)) dayNamed = true
            s = removeDay(s)
            val cmd = colorCommand(s)
            val color = whichColor(cmd)
            s = without(s, cmd)
            var dur = r.defaultDurationMin
            var named = false
            val dm = durationRx.find(s) ?: trailingHour.find(s)
            dm?.let { m ->
                named = true
                dur = if (m.groupValues.size <= 2) 60 else minutesOf(m)
                s = without(s, m)
            }
            var clock = speechTime(s)
            // «После работы заехать в аптеку и купить корм»: the part of the day covers both.
            if (with && clock.start == null) lastPart?.let { p -> clock = clock.copy(start = p.usual, part = p) }
            lastPart = if (clock.start == null) lastPart else clock.part
            // Commas inside a title stay («Купить хлеб, молоко и яйца»); fillers before it go («надо купить…» → «Купить…»).
            var title = filler.replace(
                Regex("""\s*,[\s,]*""").replace(Regex("""[.\s]+""").replace(leadingVerb.replaceFirst(clock.text.trim(), ""), " "), ", ").trim(' ', ','),
                "",
            ).trim(' ', ',', ':')
            title = trailingJoin.replace(title, "").trim(' ', ',')
            title = nominative(title)
            if (aside.matches(title)) title = ""
            var date = if (repeat == null) baseDay
                else Recurrence.first(repeat, if (dayNamed) baseDay else maxOf(r.today, r.selectedDay))
            // «только не во вторник»: the next day instead.
            while (repeat == null && date.dayOfWeek.ordinal + 1 in avoid && avoid.size < 7) date = Days.shift(date, 1)
            val (start, choices) = Halves.settle(clock.start, clock.choices, clock.other, date, r, repeating = repeat != null)
            return EventDraft(
                title = if (title.isEmpty()) "" else capitalize(title),
                date = date,
                repeat = repeat,
                startMinute = start,
                part = clock.part,
                timeChoices = choices,
                durationMin = dur,
                color = color,
                symbol = if (important) EventSymbol.Bolt else guessSymbol(title),
                durationNamed = named,
                dayNamed = dayNamed,
                after = after,
                deadline = deadline?.takeIf { d -> d >= date } ?: (if (endOfDay) date else null),
                deadlineMinute = deadlineMinute,
                important = important,
                optional = optional,
            )
        }

        val drafts = Speech.assemble(pieces(said), CORRECTION, ::build, ::startsWithVerb, { relativeRx.containsMatchIn(it) }, day = { baseDay }, setDay = { baseDay = it })
        if (drafts.isEmpty()) return none(tr("Скажи или напиши, что нужно сделать."))
        // «Не надо завтра к врачу»: nothing to add; say how to remove instead of creating «Не надо к врачу».
        // «найди где свободно»: an instruction about the plan (Takt finds free time anyway), not a task.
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
        EventSymbol.Sport to listOf("спорт", "зал", "трениров", "зарядк", "бег", "пробежк", "скалодром", "бассейн", "футбол", "фитнес", "велосипед", "теннис", "плаван"),
        EventSymbol.Meal to listOf("обед", "ужин", "завтрак", "кофе", "еда", "кафе", "ресторан", "перекус", "пицц"),
        EventSymbol.Book to listOf("чита", "книг", "учёб", "учеб", "урок", "курс", "лекци", "экзамен", "домашк", "английск"),
        EventSymbol.Phone to listOf("позвонить", "позвони", "звонок", "перезвонить", "набрать", "подзвонити", "зателефонувати", "дзвінок", "передзвонити"),
        EventSymbol.Screen to listOf("встреч", "созвон", "планёрк", "планерк", "митинг", "зум", "совещ", "собеседован"),
        EventSymbol.Work to listOf("работ", "проект", "отчёт", "отчет", "дедлайн", "офис", "презентац", "клиент"),
        EventSymbol.Leaf to listOf("отдых", "прогулк", "гулять", "йог", "медитац", "сон", "парк", "массаж", "спа"),
        EventSymbol.Bag to listOf("магазин", "купить", "покуп", "посылк", "заказ", "аптек", "продукт", "рынок"),
        EventSymbol.Bolt to listOf("срочно", "энерги", "зарядить"),
    )

    /** A pictogram from the words of a title («Скалодром» → sport); the neutral calendar when nothing fits. */
    fun guessSymbol(title: String): EventSymbol {
        val t = title.lowercase()
        return symbolWords.firstOrNull { (_, ws) -> ws.any { w -> Regex("""(^|[^\p{L}])$w""").containsMatchIn(t) } }?.first ?: EventSymbol.Calendar
    }

    private fun none(message: String) = InterpretResult(InterpretAction.None, clarifications = listOf(message))
}
