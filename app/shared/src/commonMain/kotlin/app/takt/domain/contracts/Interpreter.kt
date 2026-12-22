package app.takt.domain.contracts

import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Turns a spoken or typed phrase into a strict, checkable result. Implementations never change the calendar:
 * they return drafts, and ordinary code validates ids, dates, durations, colours and overlaps before anything is saved.
 * The local rule-based implementation is the default; a remote AI adapter can wrap it (see RemoteCommandInterpreter).
 */
interface CommandInterpreter {
    suspend fun interpret(request: InterpretRequest): InterpretResult
}

/** Everything an interpreter may use. [existing] is needed to recolour events by name. */
@Serializable
data class InterpretRequest(
    val phrase: String,
    val locale: String = "ru-RU",
    /** Today's local date in [timeZone]: «завтра» is relative to it. */
    val today: LocalDate,
    /** The day open in the app: phrases without a day word go there. */
    val selectedDay: LocalDate,
    val timeZone: String,
    val defaultDurationMin: Int,
    val existing: List<EventSummary> = emptyList(),
    /** Minutes since local midnight now, for «через 2 часа»; null when unknown. */
    val nowMinute: Int? = null,
)

/** The part of an existing event an interpreter may see. */
@Serializable
data class EventSummary(
    val id: String,
    val title: String,
    val date: LocalDate,
    val startMinute: Int? = null,
    val durationMin: Int,
    val color: EventColor,
)

@Serializable
enum class InterpretAction {
    /** New events: see [InterpretResult.drafts]. */
    @SerialName("create") Create,
    /** Recolour one existing event: see [InterpretResult.recolor]. */
    @SerialName("recolor") Recolor,
    /** Move, shift, rename, delete or mark done an existing event: see [InterpretResult.edit]. */
    @SerialName("edit") Edit,
    /** A change of the whole day («я задерживаюсь на час»): see [InterpretResult.replan]. */
    @SerialName("replan") Replan,
    /** Nothing to do; [InterpretResult.clarifications] says what is missing. */
    @SerialName("none") None,
}

/**
 * The strict result schema (also the JSON an external model must return).
 * [clarifications] are questions or hints shown next to the field («Назови цвет…»), [warnings] are notes
 * that do not block («Длительность по умолчанию»).
 */
@Serializable
data class InterpretResult(
    val action: InterpretAction,
    val drafts: List<EventDraft> = emptyList(),
    val recolor: RecolorChange? = null,
    val edit: EditChange? = null,
    val replan: ReplanIntent? = null,
    val clarifications: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    /** Name of the on-device model that produced this result; null for the rule-based parser. */
    val source: String? = null,
)

/**
 * A new event that is not saved yet. [startMinute] null means no time was heard.
 * [durationNamed] is false when [durationMin] is the default from settings.
 */
@Serializable
data class EventDraft(
    val title: String,
    val date: LocalDate,
    val startMinute: Int? = null,
    val durationMin: Int,
    val color: EventColor = EventColor.Gray,
    val symbol: EventSymbol = EventSymbol.Calendar,
    val durationNamed: Boolean = false,
    /** «Каждый вторник», «по будням»: the draft is the first occurrence. */
    val repeat: app.takt.domain.model.Repeat? = null,
    /** The person named the day («завтра», «в пятницу»); false when it is just the selected day. */
    val dayNamed: Boolean = true,
    /** «после него», «сразу после»: starts after the draft before it. */
    val after: Boolean = false,
    /** «до пятницы», «к понедельнику»: done by this day; the task itself goes to a free window before it. */
    val deadline: LocalDate? = null,
    /** «до обеда», «до 18:00»: done by this minute of its day. */
    val deadlineMinute: Int? = null,
    /** «срочно», «важно», «обязательно»: planned first. */
    val important: Boolean = false,
    /** «если будет время», «по возможности»: planned last, never pushes anything out. */
    val optional: Boolean = false,
    /**
     * Only a part of the day was said («вечером», «после обеда»): [startMinute] is a suggestion inside it,
     * the planner may move it within the part, and the review says «вечером», not a clock time.
     */
    val part: DayPart? = null,
    /**
     * The clock time could mean either of these («в половине седьмого» — 6:30 or 18:30). [startMinute] holds the
     * likelier one, but the app asks before saving: a wrong guess could make the person miss something.
     */
    val timeChoices: List<Int> = emptyList(),
    /** «Если будет дождь, отменить пробежку»: the condition said before the task, kept with it (shown in its note). */
    val condition: String? = null,
)

/** Parts of the day, with the minutes a task said «вечером» may start in. */
@Serializable
enum class DayPart(val from: Int, val to: Int, val usual: Int) {
    @SerialName("morning") Morning(6 * 60, 12 * 60, 9 * 60),
    @SerialName("afternoon") Afternoon(12 * 60, 17 * 60, 13 * 60),
    @SerialName("evening") Evening(17 * 60, 23 * 60, 19 * 60),
    @SerialName("night") Night(21 * 60, 24 * 60, 22 * 60);

    fun holds(minute: Int): Boolean = minute in from until to
}

@Serializable
enum class ReplanKind {
    /** «Я задерживаюсь на час»: everything not fixed from now on moves later by [ReplanIntent.minutes]. */
    @SerialName("late") Late,
    /** «Перенеси всё необязательное на завтра»: optional tasks of the day go to [ReplanIntent.dayOffset]. */
    @SerialName("postpone_optional") PostponeOptional,
    /** «Освободи мне два часа вечером»: movable tasks leave a free stretch of [ReplanIntent.minutes] in [ReplanIntent.part]. */
    @SerialName("free") Free,
    /** «Сегодня ничего не успеваю»: what is left of today, except fixed meetings, goes to tomorrow. */
    @SerialName("give_up_today") GiveUpToday,
    /** «Встреча закончилась раньше»: the meeting going on now ends now, the next tasks may start earlier. */
    @SerialName("ended_early") EndedEarly,
    /** «Мне нужен перерыв»: a break of [ReplanIntent.minutes] now, movable tasks shift after it. */
    @SerialName("break") Break,
}

/** A spoken change of the whole day. The app shows what would change before applying it. */
@Serializable
data class ReplanIntent(
    val kind: ReplanKind,
    val minutes: Int = 0,
    val dayOffset: Int = 1,
    val part: DayPart? = null,
)

/** Recolouring: [candidateIds] has one id when the match is unique, several when the person must choose. */
@Serializable
data class RecolorChange(
    val candidateIds: List<String>,
    val color: EventColor,
)

@Serializable
enum class EditKind {
    /** To another day and/or time: [EditChange.date], [EditChange.startMinute] (null keeps that part). */
    @SerialName("move") Move,
    /** Later (positive) or earlier by [EditChange.shiftMin]. */
    @SerialName("shift") Shift,
    @SerialName("rename") Rename,
    @SerialName("delete") Delete,
    @SerialName("done") Done,
}

/** A spoken change of an existing event; [candidateIds] has several ids when the person must choose. */
@Serializable
data class EditChange(
    val candidateIds: List<String>,
    val kind: EditKind,
    val date: LocalDate? = null,
    val startMinute: Int? = null,
    val shiftMin: Int = 0,
    val title: String = "",
)
