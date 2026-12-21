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
