package app.takt.logic

import app.takt.domain.text.tr

import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.CommandInterpreter
import app.takt.domain.contracts.EventDraft
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.contracts.InterpretResult
import app.takt.domain.contracts.LanguageModel
import app.takt.domain.contracts.ModelAnswer
import app.takt.domain.contracts.RecolorChange
import app.takt.domain.model.EventColor
import app.takt.domain.text.Ru
import app.takt.domain.time.Days
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json

/**
 * Layers of phrase parsing, cheapest first:
 * 1. the rule-based parser answers at once and is enough for ordinary phrases;
 * 2. Apple's on-device model (iOS 26), free and offline;
 * 3. a cloud model with the person's own key (Groq, OpenRouter…), for phones without layer 2.
 * Layers 2 and 3 are asked only when layer 1 is unsure ([Confidence.unsure]) and only if available and allowed.
 * Every answer goes through [ModelPrompt.decode]; anything wrong, slow or failed moves on, and in the end the rules'
 * result is used.
 */
class LayeredInterpreter(
    private val rules: CommandInterpreter,
    /** Models in the order to ask them; read on every phrase, so settings changes apply at once. */
    private val models: () -> List<LanguageModel>,
    private val enabled: () -> Boolean,
    private val timeoutMs: Long = 25_000,
) : CommandInterpreter {
    /** Why the last helpful model could not help (a cloud error worth telling the person), or null. */
    var lastProblem: String? = null
        private set

    private fun ready(): List<LanguageModel> = if (!enabled()) emptyList() else models().filter { it.availability() is Availability.Available }

    /** True when the next unsure phrase may go to a model (for the «Думаю…» label). */
    fun modelReady(): Boolean = ready().isNotEmpty()

    override suspend fun interpret(request: InterpretRequest): InterpretResult {
        lastProblem = null
        val base = rules.interpret(request)
        val list = ready()
        if (list.isEmpty()) return base
        Confidence.unsure(request.phrase, base) ?: return base
        for (model in list) {
            val json = try {
                withTimeoutOrNull(timeoutMs) { model.answer(ModelPrompt.instructions(request), request.phrase.trim()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (!model.onDevice) lastProblem = e.message
                null
            } ?: continue
            val decoded = ModelPrompt.decode(json, request) ?: continue
            // A model that understood nothing is no better than the rules' own hint.
            if (decoded.action == InterpretAction.None && base.action != InterpretAction.None) continue
            lastProblem = null
            return decoded.copy(source = model.name)
        }
        return base
    }
}

/** When the rule-based result should be double-checked by the model. */
object Confidence {
    private val opts = setOf(RegexOption.IGNORE_CASE)
    private const val B = """(?<![\p{L}\p{N}])"""

    /** Words the rules do not understand; when they stay in a title the parse is probably wrong. */
    private val unknown = listOf(
        Regex(B + """(понедельник|вторник|сред[уаы]|четверг|пятниц|суббот|воскресень)""", opts),
        Regex(B + """\d{1,2}\s+(январ|феврал|марта|апрел|мая|июн|июл|август|сентябр|октябр|ноябр|декабр)""", opts),
        Regex(B + """(через\s+(\d+|неделю|месяц|день|два|три|пару)|на\s+следующей\s+неделе|на\s+выходных|в\s+выходные|числа)""", opts),
        Regex(B + """(утром|вечером|днём|днем|ночью|в\s+обед|полдень|полночь|половин[аеу]|без\s+четверти|четверть)""", opts),
        Regex(B + """(каждый|каждую|каждое|по\s+(понедельникам|вторникам|средам|четвергам|пятницам|субботам|воскресеньям))""", opts),
    )

    private val recolorLike = Regex("""^(сделай|выдели|пометь|отметь|раскрась)\s""", opts)

    /** A short reason when layer 2 should look at the phrase, or null when the rules' result is fine. */
    fun unsure(phrase: String, r: InterpretResult): String? {
        if (phrase.isBlank()) return null
        if (r.action == InterpretAction.None) return "ничего не найдено"
        if (r.action == InterpretAction.Recolor || r.action == InterpretAction.Edit) return null
        if (r.drafts.any { d -> unknown.any { it.containsMatchIn(d.title) } }) return "непонятные слова о времени"
        // «Сделай вечернюю тренировку розовой» reads as a new event to the rules, but is probably a recolouring.
        if (recolorLike.containsMatchIn(phrase.trim()) && r.drafts.all { it.startMinute == null }) return "похоже на смену цвета"
        for (d in r.drafts) {
            if (d.title.isBlank()) return "нет названия"
            if (d.title.any(Char::isDigit)) return "цифры в названии"
            if (d.title.split(' ').size > 6) return "слишком длинное название"
        }
        return null
    }
}

/** Instructions for the model and the strict check of its answer. */
object ModelPrompt {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val english = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    fun instructions(r: InterpretRequest): String = buildString {
        appendLine("You turn one short Russian phrase into entries for the calendar app «Такт». Answer only in the required structure.")
        appendLine("Today is ${r.today} (${english[r.today.dayOfWeek.ordinal]}). The day open in the app is ${r.selectedDay}; a phrase without a day goes there.")
        appendLine("Dates of the next two weeks, use them instead of counting:")
        for (i in 0..13) {
            val d = Days.shift(r.today, i)
            val word = when (i) { 0 -> ", сегодня"; 1 -> ", завтра"; 2 -> ", послезавтра"; else -> "" }
            appendLine("- $d ${english[d.dayOfWeek.ordinal]} (${Ru.weekdayOf(d.dayOfWeek)}$word)")
        }
        appendLine("A weekday name means the nearest such day after today. «На выходных» means the coming Saturday.")
        appendLine("Several things in one phrase are several events. Use action \"create\" for new events.")
        appendLine("start is 24-hour \"HH:MM\". «утром» without a number is 09:00, «днём» 13:00, «вечером» 19:00, «в обед» 13:00, «половина восьмого вечера» 19:30. Leave start empty when nothing about time is said.")
        appendLine("minutes is the duration only when the phrase names it (\"на час\" = 60, \"полтора часа\" = 90), otherwise 0.")
        appendLine("color only when the phrase asks for one: gray (без цвета), yellow (жёлтый), lime (зелёный), sky (голубой, синий), pink (розовый), orange (оранжевый), aqua (бирюзовый). Otherwise gray.")
        appendLine("title: short, in Russian, first letter capital, without the date, time, duration or colour words.")
        appendLine("If the phrase asks to change the colour of an existing event (покрась, перекрась, сделай … цветом), use action \"recolor\" with recolorId from the list below and recolorColor.")
        appendLine("If the phrase is not about the calendar, use action \"none\" and put a short question in Russian into question.")
        val near = r.existing.sortedBy { kotlin.math.abs(it.date.toEpochDays() - r.selectedDay.toEpochDays()) }.take(40)
        if (near.isNotEmpty()) {
            appendLine("Existing events (id | date | time | title):")
            near.forEach { e -> appendLine("${e.id} | ${e.date} | ${e.startMinute?.let(Ru::time) ?: "-"} | ${e.title}") }
        }
    }

    /** Checks the model's JSON against the request; null when it cannot be trusted. */
    fun decode(text: String, r: InterpretRequest): InterpretResult? {
        val a = runCatching { json.decodeFromString(ModelAnswer.serializer(), text.trim()) }.getOrNull() ?: return null
        return when (a.action.lowercase()) {
            "create" -> {
                val drafts = a.events.mapNotNull { e -> draft(e.title, e.date, e.start, e.minutes, e.color, r) }
                if (drafts.isEmpty() || drafts.size != a.events.size) return null
                InterpretResult(
                    InterpretAction.Create, drafts,
                    warnings = if (drafts.any { !it.durationNamed }) listOf(tr("Длительность по умолчанию — {0} мин.", r.defaultDurationMin)) else emptyList(),
                )
            }
            "recolor" -> {
                // Only an id that really exists, and only a known colour.
                val target = r.existing.firstOrNull { it.id == a.recolorId } ?: return null
                val color = EventColor.entries.firstOrNull { it.key == a.recolorColor.lowercase() } ?: return null
                InterpretResult(InterpretAction.Recolor, recolor = RecolorChange(listOf(target.id), color))
            }
            "none" -> InterpretResult(InterpretAction.None, clarifications = listOf(a.question.trim().ifEmpty { tr("Не понял фразу. Скажи, что и когда запланировать.") }.take(200)))
            else -> null
        }
    }

    private fun draft(title: String, date: String, start: String, minutes: Int, color: String, r: InterpretRequest): EventDraft? {
        val t = title.trim().replace(Regex("""\s+"""), " ").take(80)
        if (t.isEmpty()) return null
        val d = runCatching { LocalDate.parse(date.trim()) }.getOrNull() ?: return null
        // A plan from yesterday up to a year ahead; anything else is a model mistake.
        if (d < Days.shift(r.today, -1) || d > Days.shift(r.today, 366)) return null
        val s = start.trim()
        val startMin = if (s.isEmpty()) null else Ru.parseTime(s) ?: return null
        val named = minutes in 1..1440
        return EventDraft(
            title = t.replaceFirstChar { it.uppercase() },
            date = d,
            startMinute = startMin,
            durationMin = if (named) minutes else r.defaultDurationMin,
            color = EventColor.entries.firstOrNull { it.key == color.lowercase() } ?: EventColor.Gray,
            symbol = CommandParser.guessSymbol(t),
            durationNamed = named,
        )
    }
}
