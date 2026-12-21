package app.takt.logic

import app.takt.domain.text.tr
import app.takt.domain.contracts.CommandInterpreter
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
        B + """(?:(сегодня|завтра|послезавтра)|(?:в|во)\s+(?:следующ\p{L}*\s+|эт\p{L}*\s+)?($WEEKDAYS)|через\s+(?:(\d+|$spoken|пару)\s+)?(дн(?:я|ей)|день|недел[юиь])|(?:на\s+)?(\d{1,2})(?:-?(?:го|е))?\s+(${monthNames.joinToString("|")}))""" + E,
        opts,
    )
    private const val DAY_TOKEN = """(?:понедельник|вторник|сред|четверг|пятниц|суббот|воскресень)\p{L}*"""
    private val dayTokenRx = Regex(DAY_TOKEN, opts)

    /** «каждый день», «по будням», «по выходным», «каждый вторник», «по вторникам и четвергам», «каждую неделю», «каждый месяц». */
    private val repeatRx = Regex(
        B + """(?:(кажд\p{L}*\s+(?:день|дня)|ежедневно)|(по\s+будн\p{L}*(?:\s+дням)?|кажд\p{L}*\s+будн\p{L}*\s+(?:день|дня))|(по\s+выходным|кажд\p{L}*\s+выходн\p{L}*)|((?:кажд\p{L}*|по)\s+$DAY_TOKEN(?:\s*(?:,|и)\s*$DAY_TOKEN)*)|(кажд\p{L}*\s+недел\p{L}*|еженедельно)|(кажд\p{L}*\s+месяц\p{L}*|ежемесячно))""" + E,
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
            else -> {
                val month = monthNames.indexOf(g[6].lowercase()) + 1
                val day = g[5].toIntOrNull() ?: return null
                val thisYear = runCatching { LocalDate(today.year, month, day) }.getOrNull() ?: return null
                if (thisYear < today) runCatching { LocalDate(today.year + 1, month, day) }.getOrNull() else thisYear
            }
        }
    }
    private val splitRx = Regex(
        """[;\n!?]+|\.(?!\d)|,?\s+(?:и|а|потом|затем)\s+(?=в\s|во\s|на\s|$B$RELATIVE$E)|,\s*(?=в\s+\d|(?:в|во)\s+(?:следующ\p{L}*\s+)?(?:$WEEKDAYS)$E|$B$RELATIVE$E)""",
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
    private val leadingJoin = Regex("""^(?:и|а|потом|затем)\s+""", opts)
    /** «купить», «позвонить», «сходить», «забрать», «помыться»: an infinitive starts a new task in a list. */
    private val infinitive = Regex("""^\p{L}{3,}(?:ть|ти|чь|ться|тись)$""", opts)
    private val andVerb = Regex("""\s+(?:и|а|потом|затем)\s+(?=\p{L}{3,}(?:ть|ти|чь|ться|тись)(?:[\s,.]|$))""", opts)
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
    internal fun pieces(phrase: String): List<String> = phrase.split(splitRx).flatMap { part ->
        val merged = mutableListOf<String>()
        for (chunk in part.split(numberComma).map { it.trim() }.filter { it.isNotEmpty() }) {
            val prev = merged.lastOrNull()
            val n = words.findAll(chunk).count()
            val listItem = prev != null && startsWithVerb(prev) && !startsWithVerb(chunk) && n <= 3 && clockRx.find(chunk) == null && !relativeRx.containsMatchIn(chunk)
            val colour = prev != null && colorCommand(", " + chunk)?.let { m -> m.range.first <= 3 } == true
            if (listItem || colour) merged[merged.size - 1] = prev + ", " + chunk else merged += chunk
        }
        merged.flatMap { it.split(andVerb) }.map { filler.replace(it.trim(), "") }.filter { it.isNotBlank() && !aside.matches(it.trim()) }
    }

    /** Speech fillers before a task: «так», «ну», «надо», «ещё», «у меня»… */
    private val filler = Regex("""^(?:(?:так|ну|вот|короче|значит|ладно|а|и|ещё|еще|также|также ещё|потом|мне|у меня|я)\s+)*(?:(?:надо|нужно|не забыть|хочу|бы)\s+)*(?:где-то\s+)?""", opts)
    /** Asides that are no task: «я забыл», «так», «вроде всё». */
    private val aside = Regex("""^(?:(?:а|и|ещё|еще|я|вроде|кажется|ну|так|вот|всё|все|это)\s*)*(?:забыл\p{L}*|всё|все|так|ну|вот)?[.!?]*$""", opts)
    private val leadingVerb = Regex("""^(?:добавь|поставь|запланируй|создай)\s+""", opts)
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

    internal class Clock(val text: String, val start: Int?)

    internal fun speechTime(s: String): Clock {
        val m = clockRx.find(s)
        if (m == null) {
            // «вечером» alone: the usual time of that part of the day.
            val p = partOfDayRx.find(s) ?: return Clock(s, null)
            val minute = when (p.value.lowercase().take(3)) { "утр" -> 9 * 60; "дне", "днё" -> 13 * 60; "веч" -> 19 * 60; else -> 22 * 60 }
            return Clock(without(s, p), minute)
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
        return Clock(rest, if (h in 0..23 && mm in 0..59) h * 60 + mm else null)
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
        val s = clean.trimEnd('.', '!', '?', ' ')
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

    fun parse(request: InterpretRequest): InterpretResult {
        // A phrase in Latin letters goes to the English rules, whatever the interface language.
        if (EnglishParser.handles(request.phrase)) return EnglishParser.parse(request)
        // Ukrainian: the words the rules act on become Russian; titles stay as said.
        val r = if (app.takt.domain.text.Lang.uk || Ukrainian.looksUkrainian(request.phrase)) request.copy(phrase = Ukrainian.normalize(request.phrase)) else request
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
        val drafts = pieces(r.phrase).map { it.trim() }.filter { it.isNotEmpty() }.map { v ->
            var s = spaces.replace(leadingJoin.replaceFirst(v, ""), " ")
            val rm = repeatRx.find(s)
            val repeat = rm?.let(::repeatOf)
            s = without(s, rm)
            if (relativeRx.containsMatchIn(s)) dayNamed = true
            s = removeDay(s)
            val cmd = colorCommand(s)
            val color = whichColor(cmd)
            s = without(s, cmd)
            var dur = r.defaultDurationMin
            var named = false
            durationRx.find(s)?.let { m ->
                named = true
                val special = m.groupValues[1]
                val h = m.groupValues[2]
                val extra = m.groupValues[3]
                val min = m.groupValues[4]
                dur = when {
                    special.isNotEmpty() -> if (special.lowercase().contains("полчаса")) 30 else 90
                    min.isNotEmpty() -> wordsToNum(min).toInt()
                    else -> kotlin.math.round(wordsToNum(h.ifEmpty { "1" }) * 60).toInt() + (if (extra.isNotEmpty()) wordsToNum(extra).toInt() else 0)
                }
                s = without(s, m)
            }
            val clock = speechTime(s)
            // Commas inside a title stay («Купить хлеб, молоко и яйца»); fillers before it go («надо купить…» → «Купить…»).
            val title = filler.replace(
                Regex("""\s*,[\s,]*""").replace(Regex("""[.\s]+""").replace(leadingVerb.replaceFirst(clock.text.trim(), ""), " "), ", ").trim(' ', ','),
                "",
            ).trim(' ', ',')
            val date = if (repeat == null) baseDay
                else Recurrence.first(repeat, if (dayNamed) baseDay else maxOf(r.today, r.selectedDay))
            EventDraft(
                title = if (title.isEmpty()) "" else capitalize(title),
                date = date,
                repeat = repeat,
                startMinute = clock.start,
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
        EventSymbol.Sport to listOf("спорт", "зал", "трениров", "зарядк", "бег", "пробежк", "скалодром", "бассейн", "футбол", "фитнес", "велосипед", "теннис", "плаван"),
        EventSymbol.Meal to listOf("обед", "ужин", "завтрак", "кофе", "еда", "кафе", "ресторан", "перекус", "пицц"),
        EventSymbol.Book to listOf("чита", "книг", "учёб", "учеб", "урок", "курс", "лекци", "экзамен", "домашк", "английск"),
        EventSymbol.Screen to listOf("встреч", "созвон", "звонок", "позвонить", "планёрк", "планерк", "митинг", "зум", "совещ", "собеседован"),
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
