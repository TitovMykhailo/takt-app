package app.takt.domain.model

import app.takt.domain.text.tr

import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Event colours. [key] is the stable storage and command value; [label] is shown to people. */
@Serializable
enum class EventColor(val key: String, private val ru: String) {
    @SerialName("gray") Gray("gray", "Без цвета"),
    @SerialName("yellow") Yellow("yellow", "Жёлтый"),
    @SerialName("lime") Lime("lime", "Зелёный"),
    @SerialName("sky") Sky("sky", "Голубой"),
    @SerialName("pink") Pink("pink", "Розовый"),
    @SerialName("orange") Orange("orange", "Оранжевый"),
    @SerialName("aqua") Aqua("aqua", "Бирюзовый");

    val label: String get() = tr(ru)

    companion object {
        fun fromKey(key: String?): EventColor = entries.firstOrNull { it.key == key } ?: Gray
    }
}

/** Pictograms of the editor (two rows of four) plus [Calendar], the neutral one of parsed and imported events. */
@Serializable
enum class EventSymbol(val key: String, private val ru: String) {
    @SerialName("calendar") Calendar("calendar", "Календарь"),
    @SerialName("book") Book("book", "Чтение"),
    @SerialName("sport") Sport("sport", "Спорт"),
    @SerialName("screen") Screen("screen", "Встреча"),
    @SerialName("meal") Meal("meal", "Еда"),
    @SerialName("work") Work("work", "Работа"),
    @SerialName("leaf") Leaf("leaf", "Отдых"),
    @SerialName("bolt") Bolt("bolt", "Энергия"),
    @SerialName("bag") Bag("bag", "Покупки"),
    @SerialName("phone") Phone("phone", "Звонок");

    val label: String get() = tr(ru)

    companion object {
        /** The eight choices of the editor grid, in reading order. */
        val editorChoices: List<EventSymbol> = listOf(Book, Sport, Screen, Phone, Meal, Work, Leaf, Bag)
        fun fromKey(key: String?): EventSymbol = entries.firstOrNull { it.key == key } ?: Calendar
    }
}

/**
 * A sticker on an event tile.
 * [x] and [y] are percentages (0–100) of the free space left after the sticker, so it always stays inside the tile.
 * [s] is the scale 0.6–2.0 in steps of 0.2, [r] the rotation in degrees (steps of 15, normalised to −180..180).
 * [k] is a built-in kind (`tik`, `star`, `heart`, `flower`, `bolt`) or `img:<blobId>` for a person's own image.
 */
@Serializable
data class Decal(
    val id: String,
    val k: String,
    val x: Double,
    val y: Double,
    val s: Double = 1.0,
    val r: Int = 0,
)

/** A link or a stored file. Files live in the blob store; the event keeps only the description. */
@Serializable
sealed interface Attachment {
    @Serializable
    @SerialName("link")
    data class Link(val url: String) : Attachment

    @Serializable
    @SerialName("file")
    data class File(val blobId: String, val name: String, val mime: String, val size: Long) : Attachment {
        val isVideo: Boolean get() = mime.startsWith("video/")
    }
}

/**
 * One calendar entry. [startMinute] counts minutes from local midnight of [date] in [timeZone];
 * null means an event without time («Без времени»), which still has a duration for the planner.
 */
@Serializable
data class TaktEvent(
    val id: String,
    val title: String,
    val date: LocalDate,
    val startMinute: Int? = null,
    val durationMin: Int,
    val timeZone: String,
    val done: Boolean = false,
    val color: EventColor = EventColor.Gray,
    val symbol: EventSymbol = EventSymbol.Calendar,
    val note: String = "",
    val attachments: List<Attachment> = emptyList(),
    val decals: List<Decal> = emptyList(),
    /** Ids of [Person]s taking part. */
    val people: List<String> = emptyList(),
    /** The [Series] this event is one occurrence of; empty for a single event. */
    val seriesId: String = "",
    /**
     * A meeting or appointment at an agreed time («созвон с командой в 15», a doctor, a train): replanning the day
     * never moves it. Tasks the person or the planner put somewhere are not fixed.
     */
    val fixed: Boolean = false,
    /** «Если будет время»: planned last and the first to go when the day gets full. */
    val optional: Boolean = false,
    /** «Срочно», «важно»: planned first and never pushed to another day without asking. */
    val important: Boolean = false,
    /** «До пятницы»: the last day it may be done; replanning never moves it past this day. */
    val deadline: LocalDate? = null,
) {
    val hasTime: Boolean get() = startMinute != null
    val endMinute: Int? get() = startMinute?.plus(durationMin)
}

/** Profile and app preferences, saved automatically. */
@Serializable
data class UserSettings(
    val name: String = "",
    val defaultDurationMin: Int = 30,
    /**
     * «Запоминать длительность»: learn the person's usual lengths from their own tasks and corrections (on this
     * device only, off until they turn it on). See [app.takt.logic.Durations].
     */
    val learnDurations: Boolean = false,
    /** Lengths the person set by hand: `name:<first words>` or `kind:<kind>` → minutes. */
    val durationRules: Map<String, Int> = emptyMap(),
    val started: Boolean = false,
    /** The «Начни со встречи» card on the day was closed (or a meeting was recorded). */
    val meetingIntroDone: Boolean = false,
    /** The day (ISO date) the «Не успел раньше» card was put off; it comes back the next day. */
    val leftoversHiddenOn: String = "",
    /** Background of the main screens: a preset key (see Backdrop) or `img:<blobId>` for a person's photo. */
    val background: String = "plain",
    /** Ask the on-device model when the rule-based parser is unsure (only where such a model exists). */
    val smartParsing: Boolean = true,
    /** Voice screen: start listening at once, stop after a pause and open the review by itself. */
    val voiceAuto: Boolean = true,
    /** Soft sounds for added / done / the whole day done / removed. */
    val sounds: Boolean = true,
    /** Minutes before a timed event for the reminder; 0 turns it off. */
    val remindBefore: Int = 10,
    /** A short plan of the day in the morning, at [morningMinute]. */
    val morningDigest: Boolean = true,
    val morningMinute: Int = 8 * 60,
    /** «Как прошёл день?» in the evening, on days with events and no journal page yet. */
    val eveningDigest: Boolean = true,
    val eveningMinute: Int = 21 * 60,
    /** The event going on now on the Lock Screen and in the Dynamic Island. */
    val liveActivity: Boolean = true,
    /** The notification permission was offered once (after the first event); never nag again. */
    val remindersAsked: Boolean = false,
    /** Interface language: "auto" (the system's), "ru" or "en". */
    val language: String = "auto",
    /** The language of dictation: "auto" (the interface language), "ru", "uk" or "en" — set apart for people who read one and speak another. */
    val speechLanguage: String = "auto",
    /**
     * Text size on top of the system's: 1.0 (as in the system), 1.15, 1.3. For people who keep the phone's text
     * small for other apps, or whose system has no larger step; layouts already follow the system's own scale.
     */
    val textScale: Float = 1f,
    /** Tik's costume (see TikCostumes) and the costumes won with streaks; won ones stay even if events go. */
    val tikCostume: String = "",
    val tikUnlocked: List<String> = emptyList(),
    /** The most days with done tasks ever counted: Tik's progress only grows, deleting old tasks takes nothing away. */
    val tikDays: Int = 0,
    /** Show events of the phone's calendars (iCloud, Google…) on the day screen. */
    val showSystemCalendar: Boolean = false,
    /** Keep the «Такт» calendar on the phone in step with Takt, both ways. */
    val syncSystemCalendar: Boolean = false,
    /** Ask for Face ID / Touch ID / the device code when the app opens (where the platform supports it). */
    val lockApp: Boolean = false,
    /** The calendar, journal and meetings on every device of the same iCloud account; per device. */
    val icloud: Boolean = true,
    /** Hard phrases (the rules are unsure) may go to the AI of Takt on the Takt server; off until the person allows. */
    val serverAi: Boolean = false,
    /** Happy moments so far (a day closed, meeting takeaways): the App Store rating is asked at the 3rd and the 20th. */
    val goodMoments: Int = 0,
    /** A cloud model the person connected with their own key; asked only when the rules (and Apple's model) cannot help. */
    val cloud: CloudAi = CloudAi(),
    /** How the app is used, counted on this device only (see [Usage]); off with [countUsage]. */
    val usage: Usage = Usage(),
    val countUsage: Boolean = true,
)

/**
 * Private usage numbers: counts and days, never a word of what was said or planned. They stay on this device:
 * not in iCloud, not in a backup, not sent anywhere (the app has no analytics service at all). The person sees
 * every number in «Статистика» and can switch counting off, which also clears them.
 */
@Serializable
data class Usage(
    /** Epoch seconds of the first launch that counted. */
    val firstAt: Long = 0,
    /** Days (epoch days) the app was opened, at most the last 400. */
    val days: List<Int> = emptyList(),
    /** Seconds from the first launch to the first saved plan; null until then. */
    val firstPlanSeconds: Long? = null,
    val onboarding: String = "",
    val phrases: Int = 0,
    val plansSaved: Int = 0,
    /** A task in the review was edited or removed before saving: the recognition got something wrong. */
    val corrections: Int = 0,
    /** The app asked «утром или вечером?». */
    val timeQuestions: Int = 0,
    val replansShown: Int = 0,
    val replansApplied: Int = 0,
    val undos: Int = 0,
    val voiceErrors: Int = 0,
)

/**
 * Settings of the cloud layer. [key] stays in the app's own storage on this device: it is never in the code,
 * never exported and only sent to [provider]'s address.
 */
@Serializable
data class CloudAi(
    /** `groq`, `openrouter` or `custom`. */
    val provider: String = "groq",
    val key: String = "",
    /** Empty means the provider's default model. */
    val model: String = "",
    /** Only for `custom`: an OpenAI-compatible chat/completions address. */
    val url: String = "",
    val enabled: Boolean = true,
    /** Every phrase goes to the cloud model, not only the hard ones: more accurate, less private. Off by default. */
    val everyPhrase: Boolean = false,
)

/** A sticker image a person added to the library; the bytes live in the blob store. */
@Serializable
data class CustomSticker(val blobId: String, val width: Int, val height: Int)

/** Everything the app stores, written as one document per transaction. */
@Serializable
data class CalendarData(
    val events: List<TaktEvent> = emptyList(),
    val settings: UserSettings = UserSettings(),
    val stickers: List<CustomSticker> = emptyList(),
    /** «Страница дня»: the journal, one page per date. */
    val pages: List<DayPage> = emptyList(),
    /** «Люди»: friends to put on events and to exchange events with. */
    val people: List<Person> = emptyList(),
    /** Two-way sync with the phone: the «Такт» calendar's id and the event ↔ item pairs. */
    val syncCalendar: String = "",
    val syncLinks: List<SyncLink> = emptyList(),
    /** Repeating events: each occurrence is an ordinary event; the series adds new ones ahead (see Recurrence). */
    val series: List<Series> = emptyList(),
    /** Recorded meetings: the text as it was said, the audio and the takeaways, each bound to an event. */
    val meetings: List<Meeting> = emptyList(),
)

/** A piece of the transcript, [at] seconds from the start of the recording. */
@Serializable
data class MeetingPiece(val at: Int, val text: String)

/** What the meeting came to: a short retelling, the main points and the tasks; [source] names the AI, empty for the rules. */
@Serializable
data class MeetingSummary(
    val summary: String = "",
    val takeaways: List<String> = emptyList(),
    val actions: List<String> = emptyList(),
    val source: String = "",
)

/**
 * A recorded meeting bound to [eventId]. [pieces] grow while recording (saved as they come, so nothing is lost),
 * [marks] are the seconds where «Важный момент» was pressed, [audio] is the blob of the sound file.
 */
@Serializable
data class Meeting(
    val id: String,
    val eventId: String,
    val seconds: Int = 0,
    val pieces: List<MeetingPiece> = emptyList(),
    val marks: List<Int> = emptyList(),
    val audio: String = "",
    val audioMime: String = "",
    val audioSize: Long = 0,
    val summary: MeetingSummary? = null,
    /** Notes written by hand during the meeting (Apple Pencil), already turned into text. */
    val handNotes: String = "",
    /** The tasks of [summary] already done (their text). */
    val doneActions: List<String> = emptyList(),
) {
    /** Tasks of the meeting not done yet. */
    val openActions: List<String> get() = summary?.actions.orEmpty().filter { it !in doneActions }

    val text: String get() = pieces.joinToString(" ") { it.text.trim() }.trim()
}

@Serializable
enum class RepeatKind {
    @SerialName("daily") Daily,
    @SerialName("weekdays") Weekdays,
    /** On [Repeat.days] (ISO 1 = Monday … 7 = Sunday); none means the weekday of the first occurrence. */
    @SerialName("weekly") Weekly,
    /** On the day of the month of the first occurrence; months without that day are skipped. */
    @SerialName("monthly") Monthly,
}

/** How an event repeats. [until] is the last day an occurrence may fall on; null repeats with no end. */
@Serializable
data class Repeat(val kind: RepeatKind, val days: List<Int> = emptyList(), val until: LocalDate? = null)

/**
 * A repeating event. Occurrences up to [filledTo] were made already (deleted ones stay deleted);
 * new ones copy the latest occurrence, so changing «this and following» changes what comes next.
 */
@Serializable
data class Series(val id: String, val repeat: Repeat, val start: LocalDate, val filledTo: LocalDate)

/** A Takt event and its copy in the phone's «Такт» calendar, with fingerprints of both as of the last sync. */
@Serializable
data class SyncLink(val taktId: String, val systemId: String, val taktHash: String, val systemHash: String)

/** A friend. The colour paints the avatar circle with the initials. */
@Serializable
data class Person(val id: String, val name: String, val color: EventColor = EventColor.Sky) {
    val initials: String get() = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
}

/**
 * A journal page bound to a day of the calendar: how it felt, a few lines (typed or dictated), photos.
 * [mood] is 1..5 (null = not set); photos are blob ids.
 */
@Serializable
data class DayPage(
    val date: LocalDate,
    val mood: Int? = null,
    val text: String = "",
    val photos: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = mood == null && text.isBlank() && photos.isEmpty()
}
