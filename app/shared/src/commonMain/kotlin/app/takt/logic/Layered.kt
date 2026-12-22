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
import app.takt.domain.contracts.DayPart
import app.takt.domain.contracts.ReplanIntent
import app.takt.domain.contracts.ReplanKind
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
    /**
     * Models asked about every phrase, not only when the rules are unsure. On-device models by default: they are
     * free and private, and the rules miss most of their own mistakes (see [Confidence]).
     */
    private val always: (LanguageModel) -> Boolean = { it.onDevice },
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
        // Commands the rules recognise exactly («я задерживаюсь на час», «перенеси …», «покрась …») stay with them.
        if (base.action == InterpretAction.Replan || base.action == InterpretAction.Edit || base.action == InterpretAction.Recolor) return base
        val unsure = Confidence.unsure(request.phrase, base) != null
        for (model in list) {
            if (!unsure && !always(model)) continue
            val json = try {
                // A cloud model sees the calendar only when the phrase is about an existing event.
                val withExisting = model.onDevice || Confidence.aboutExisting(request.phrase)
                withTimeoutOrNull(timeoutMs) { model.answer(ModelPrompt.instructions(request, withExisting), request.phrase.trim()) }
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

/**
 * When the rule-based result should be double-checked by a model. Measured on the validation set
 * (VoiceEvalTest prints «эскалация»): how many wrong parses it catches and how many right ones it sends needlessly.
 */
object Confidence {
    private val opts = setOf(RegexOption.IGNORE_CASE)
    private const val B = """(?<![\p{L}\p{N}])"""

    /** Words the rules act on; when they stay in a title the parse is probably wrong (ru, uk, en). */
    private val timeWords = Regex(
        B + """(понедельник|вторник|сред[уаы]|четверг|пятниц|суббот|воскресень|понеділ|вівтор|середу|четвер|п'ятниц|субот|неділ|""" +
            """январ|феврал|март|апрел|июн|июл|август|сентябр|октябр|ноябр|декабр|січн|лютого|берез|квітн|травн|червн|липн|серпн|вересн|жовтн|листопад|грудн|""" +
            """через|каждый|каждую|каждое|кожн|щодня|числа|числ|месяц|місяц|недел|тижд|month|week|\p{L}+(?:ого|ього)\s+числа|утром|вечером|ночью|зранку|ввечері|вранці|завтра|сегодня|сьогодні|""" +
            """monday|tuesday|wednesday|thursday|friday|saturday|sunday|tomorrow|tonight|today|morning|evening|afternoon|every|next\s+week|weekend|o'clock|""" +
            """\d{1,2}(?::\d{2})?\s*(?:am|pm|час|годин|хв|мин))""",
        opts,
    )
    private val leadingFiller = Regex("""^(?:ну|так|это|короче|типа|блин|ой|а|и|i|um|uh|so|like|okay|ok|well|і|та)\b""", opts)
    private val infinitive = Regex("""(?<![\p{L}])\p{L}{3,}(?:ть|ти|ться|тись|тися)(?![\p{L}])""", opts)
    private val recolorLike = Regex("""^(сделай|выдели|пометь|отметь|раскрась|покрась|перекрась|зроби|виділи|познач|розфарбуй|color|colour|make\s+\S+\s+(?:red|green|blue|yellow|pink|orange))\s""", opts)
    private val editLike = Regex("""^(перенеси|перемести|сдвинь|переименуй|удали|убери|отмени|отметь|перенеси|посунь|видали|прибери|move|reschedule|rename|delete|remove|mark)\s""", opts)

    /** The phrase is about events already in the calendar: a cloud model then needs to see them. */
    fun aboutExisting(phrase: String): Boolean = recolorLike.containsMatchIn(phrase.trim()) || editLike.containsMatchIn(phrase.trim())

    /** A short reason when a model should look at the phrase, or null when the rules' result is fine. */
    fun unsure(phrase: String, r: InterpretResult): String? {
        if (phrase.isBlank()) return null
        if (r.action == InterpretAction.Replan || r.action == InterpretAction.Recolor || r.action == InterpretAction.Edit) return null
        if (r.action == InterpretAction.None) return if (Intents.detect(phrase) != null) null else "ничего не найдено"
        if (recolorLike.containsMatchIn(phrase.trim()) && r.drafts.all { it.startMinute == null }) return "похоже на смену цвета"
        val words = phrase.trim().split(Regex("""\s+""")).size
        // A long talk read as one task has probably lost some.
        if (words >= 12 && r.drafts.size <= 1) return "длинная фраза — одно дело"
        for (d in r.drafts) {
            if (d.title.isBlank()) return "нет названия"
            if (timeWords.containsMatchIn(d.title)) return "слова о времени в названии"
            if (d.title.any(Char::isDigit)) return "цифры в названии"
            if (d.title.split(' ').size > 6) return "слишком длинное название"
            if (leadingFiller.containsMatchIn(d.title)) return "мусор в начале названия"
            if (infinitive.findAll(d.title).count() >= 2 && !Regex("""(?i)(сходить|пойти|поехать|заехать|зайти|сходити|піти|поїхати|заїхати)""").containsMatchIn(d.title)) return "два дела в одном"
        }
        return null
    }
}

/** Instructions for the model and the strict check of its answer. */
object ModelPrompt {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val english = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    /**
     * The instructions: the date table, the rules for each field, and (only when [withExisting]) the person's
     * nearby events. A cloud model gets existing events only for a recolouring phrase, so titles of the calendar
     * do not leave the device when they are not needed.
     */
    fun instructions(r: InterpretRequest, withExisting: Boolean = true): String = buildString {
        appendLine("You turn one spoken phrase (Russian, Ukrainian or English, from speech recognition: no punctuation, fillers, self-corrections, recognition errors) into entries for the day planner «Такт». Answer only in the required structure.")
        appendLine("Today is ${r.today} (${english[r.today.dayOfWeek.ordinal]}). Now is ${r.nowMinute?.let(Ru::time) ?: "unknown"}. The day open in the app is ${r.selectedDay}; a phrase without a day goes there.")
        appendLine("Dates of the next two weeks, use them instead of counting:")
        for (i in 0..13) {
            val d = Days.shift(r.today, i)
            val word = when (i) { 0 -> ", today"; 1 -> ", tomorrow"; 2 -> ", day after tomorrow"; else -> "" }
            appendLine("- $d ${english[d.dayOfWeek.ordinal]}$word")
        }
        appendLine("A weekday name means the nearest such day after today. «На выходных» / «на вихідних» / «this weekend» means the coming Saturday.")
        appendLine("Each separate thing to do is a separate event, in the order said. Fillers, asides and words like «потом», «then» are not titles. When the person corrects themselves («в пятницу, нет, в субботу», «at 5, actually 6») use only the correction.")
        appendLine("start: 24-hour \"HH:MM\" only when a clock time is said. «в 3» / «at 3» is 15:00. If an hour from 5:30 to 7:59 is said without morning/evening and the words do not tell (dinner → evening, breakfast or a run → morning), leave start empty and put both times into choices, e.g. [\"06:30\", \"18:30\"]. A time that has already passed today stays as said (the app asks the person); never move it to the evening yourself.")
        appendLine("part: when only a part of the day is said (утром / зранку / in the morning = morning; днём / после обеда / in the afternoon = afternoon; вечером / ввечері / after work = evening; перед сном / late at night = night), set part and leave start empty. Never invent a clock time.")
        appendLine("minutes is the duration only when the phrase names it (\"на час\" = 60, \"полтора часа\" = 90, \"half an hour\" = 30), otherwise 0.")
        appendLine("deadline (YYYY-MM-DD) for «до пятницы», «by Friday»; deadlineTime (HH:MM) for «до 18:00», «до обеда» (13:00), «by end of day» (18:00). A deadline is not the start.")
        appendLine("important for «срочно», «важно», «обязательно», «urgent»; optional for «если успею», «если будет время», «if I have time»; after for «потом», «после этого», «then», «after that».")
        appendLine("color only when the phrase asks for one: gray, yellow (жёлтый), lime (зелёный), sky (голубой, синий), pink (розовый), orange (оранжевый), aqua (бирюзовый). Otherwise gray.")
        appendLine("title: short, in the language of the phrase, first letter capital, the person's own words for the thing, without the date, time, duration, priority or colour words.")
        appendLine("If the phrase changes the whole day, use action \"replan\" with replanKind: late («я задерживаюсь на час», replanMinutes = 60), break («мне нужен перерыв», minutes or 15), postpone_optional («перенеси необязательное на завтра»), give_up_today («сегодня ничего не успеваю»), ended_early («встреча закончилась раньше»), free («освободи два часа вечером», replanMinutes, replanPart).")
        appendLine("If the phrase asks to change the colour of an existing event, use action \"recolor\" with recolorId from the list below and recolorColor.")
        appendLine("If the phrase holds nothing to plan (cancelling, small talk, a question), use action \"none\" and put a short reply into question.")
        val near = if (withExisting) r.existing.sortedBy { kotlin.math.abs(it.date.toEpochDays() - r.selectedDay.toEpochDays()) }.take(40) else emptyList()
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
                val drafts = a.events.mapNotNull { e -> draft(e, r) }
                if (drafts.isEmpty() || drafts.size != a.events.size) return null
                // Independent check: every title must come from the phrase (no invented tasks).
                if (drafts.any { !ModelCheck.fromPhrase(it.title, r.phrase) }) return null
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
            "replan" -> {
                val kind = ReplanKind.entries.firstOrNull { it.name.equals(a.replanKind.replace("_", ""), ignoreCase = true) } ?: return null
                val part = DayPart.entries.firstOrNull { it.name.equals(a.replanPart, ignoreCase = true) }
                InterpretResult(InterpretAction.Replan, replan = ReplanIntent(kind, a.replanMinutes.coerceIn(0, 600).let { if (it == 0) (if (kind == ReplanKind.Free) 60 else 15) else it }, part = part))
            }
            "none" -> InterpretResult(InterpretAction.None, clarifications = listOf(a.question.trim().ifEmpty { tr("Не понял фразу. Скажи, что и когда запланировать.") }.take(200)))
            else -> null
        }
    }

    private fun draft(e: app.takt.domain.contracts.ModelEvent, r: InterpretRequest): EventDraft? {
        val t = e.title.trim().replace(Regex("""\s+"""), " ").take(80)
        if (t.isEmpty()) return null
        val d = runCatching { LocalDate.parse(e.date.trim()) }.getOrNull() ?: return null
        // A plan from yesterday up to a year ahead; anything else is a model mistake.
        if (d < Days.shift(r.today, -1) || d > Days.shift(r.today, 366)) return null
        val s = e.start.trim()
        val startMin = if (s.isEmpty()) null else Ru.parseTime(s) ?: return null
        val part = DayPart.entries.firstOrNull { it.name.equals(e.part.trim(), ignoreCase = true) }
        if (e.part.isNotBlank() && part == null) return null
        // Two choices that are the same hour twelve hours apart, or none at all.
        val choices = e.choices.map { Ru.parseTime(it.trim()) ?: return null }
        if (choices.isNotEmpty() && (choices.size != 2 || kotlin.math.abs(choices[1] - choices[0]) != 720)) return null
        val deadline = e.deadline.trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: return null }
        if (deadline != null && deadline < d) return null
        val deadlineMinute = e.deadlineTime.trim().takeIf { it.isNotEmpty() }?.let { Ru.parseTime(it) ?: return null }
        val named = e.minutes in 1..1440
        return EventDraft(
            title = t.replaceFirstChar { it.uppercase() },
            date = d,
            startMinute = when { choices.isNotEmpty() -> choices.min(); part != null -> part.usual; else -> startMin },
            durationMin = if (named) e.minutes else r.defaultDurationMin,
            color = EventColor.entries.firstOrNull { it.key == e.color.lowercase() } ?: EventColor.Gray,
            symbol = CommandParser.guessSymbol(t),
            durationNamed = named,
            part = part,
            timeChoices = choices.sorted(),
            deadline = deadline,
            deadlineMinute = deadlineMinute,
            important = e.important,
            optional = e.optional,
            after = e.after,
        )
    }
}

/** Checks of a model's answer that do not trust the model. */
object ModelCheck {
    private val stop = setOf("в", "на", "с", "и", "к", "по", "за", "у", "о", "до", "з", "та", "the", "a", "an", "to", "for", "with", "and", "of", "at", "on", "my")
    private fun stems(s: String) = s.lowercase().replace('ё', 'е').split(Regex("""[^\p{L}\p{N}']+""")).filter { it.length >= 2 && it !in stop }.map { it.take(4) }.toSet()

    /** At least one word of [title] (by its first letters) was said: a model may tidy a title, not invent one. */
    fun fromPhrase(title: String, phrase: String): Boolean {
        val t = stems(title)
        return t.isEmpty() || t.intersect(stems(phrase)).isNotEmpty()
    }
}
