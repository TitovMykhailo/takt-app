package app.takt.platform

import app.takt.data.PlatformStorage
import app.takt.domain.contracts.AlertPresenter
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.CommandInterpreter
import app.takt.domain.contracts.DayPlanner
import app.takt.domain.contracts.OcrEvent
import app.takt.domain.contracts.PickKind
import app.takt.domain.contracts.PickedFile
import app.takt.domain.contracts.PlatformFiles
import app.takt.domain.contracts.SpeechEvent
import app.takt.domain.contracts.SpeechRecognizer
import app.takt.domain.contracts.TextRecognizer
import app.takt.domain.time.AppClock
import app.takt.domain.time.SystemAppClock
import app.takt.logic.LocalCommandInterpreter
import app.takt.logic.LocalDayPlanner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/** Everything a platform hands to the shared app. Unknown services fall back to honest «unavailable» stubs. */
class PlatformServices(
    val storage: PlatformStorage,
    val speech: SpeechRecognizer = NoSpeech("Запись речи здесь недоступна. Введи фразу в поле."),
    val ocr: TextRecognizer = NoOcr("Распознавание текста здесь недоступно. Введи текст со снимка вручную."),
    val files: PlatformFiles = NoFiles,
    /** Native alert (iOS, Android); null means the shared Compose alert. */
    val nativeAlert: AlertPresenter? = null,
    val interpreter: CommandInterpreter = LocalCommandInterpreter(),
    /** On-device language model for phrases the rules do not understand (iOS 26 with Apple Intelligence); null elsewhere. */
    val localModel: app.takt.domain.contracts.LanguageModel? = null,
    /** Used only by the cloud layer of phrase parsing, when the person connected a key. */
    val http: HttpPost = platformHttp,
    /** Any request with bytes and headers: the Takt server (accounts and sync). */
    val httpCall: HttpCall = platformHttpCall,
    /** How this device shows in the list of the account's devices («iPhone», «MacBook», «Windows»…). */
    val deviceName: String = "Устройство",
    /** ios, android, macos, windows, linux, web. */
    val platformId: String = "unknown",
    val planner: DayPlanner = LocalDayPlanner(),
    /** Long recordings of meetings with the text as it is said (iOS); null where there is none. */
    val meeting: app.takt.domain.contracts.MeetingRecorder? = null,
    /** Plays a meeting's recording from a transcript line (iPhone, iPad, Mac); elsewhere the file opens instead. */
    val player: app.takt.domain.contracts.SoundPlayer? = null,
    /** Keeps the screen on while a meeting is recorded (iOS); a no-op elsewhere. */
    val screenAwake: ((Boolean) -> Unit)? = null,
    /** Handwriting with Apple Pencil (iPad); null where there is none. */
    val pencil: PencilPad? = null,
    /** An open model on the phone (llama.cpp) that reads Russian and Ukrainian; null where there is none. */
    val phoneAi: app.takt.domain.contracts.PhoneAi? = null,
    /** Face ID / Touch ID / device code before the app opens (iOS); null where there is none. */
    val lock: AppLock? = null,
    /** Soft result sounds; null means silence (tests, unsupported platforms). */
    val sound: SoundPlayer? = null,
    /** Local notifications (iOS); null where the app does not schedule any. */
    val reminders: Reminders? = null,
    /** The phone's own calendars (iCloud, Google, Outlook accounts added in Settings); iOS EventKit. */
    val systemCalendar: SystemCalendar? = null,
    /** The current event on the Lock Screen and in the Dynamic Island (iOS Live Activity). */
    val liveActivity: LiveActivity? = null,
    /** The person's own cloud folder (iCloud): the calendar on all their devices. */
    val cloud: app.takt.domain.contracts.CloudDrive? = null,
    /** In-app purchases of «Такт Плюс» (App Store, StoreKit 2); null where there is no store. */
    val store: Store? = null,
    /** Text sent to the app from outside: Siri, Shortcuts, a takt://add link. */
    val inbox: Inbox? = null,
    /** Desktop: the command that starts Takt as a Claude Desktop connector (MCP over stdio). */
    val mcpCommand: String? = null,
    /** iOS: Siri and the Shortcuts actions «Добавить в Такт» and «План дня в Такте» exist. */
    val hasShortcuts: Boolean = false,
    /** Keychain for the cloud key (iOS); null keeps it in the app's own settings file. */
    val secrets: SecretStore? = null,
    val clock: AppClock = SystemAppClock,
    /** The system language ("ru", "en-GB"…), for the «auto» interface language. Russian where unknown. */
    val systemLanguage: String = "ru",
    /** Shown in the photo picker hint: «камеру или файл» on phones, «файл» on computers. */
    val hasCamera: Boolean = false,
    /** Desktop and web: Escape closes child screens. */
    val keyboardFirst: Boolean = false,
) {
    fun keepAwake(on: Boolean) { screenAwake?.invoke(on) }
}

/** [reason] is a translation key (see tr): the text follows the app's language. */
class NoSpeech(private val reason: String) : SpeechRecognizer {
    override fun availability(): Availability = Availability.Unavailable(app.takt.domain.text.tr(reason))
    override fun listen(locale: String): Flow<SpeechEvent> = emptyFlow()
    override fun stop() {
}
    override val sendsAudioOffDevice: Boolean = false
}

class NoOcr(private val reason: String) : TextRecognizer {
    override fun availability(): Availability = Availability.Unavailable(app.takt.domain.text.tr(reason))
    override fun recognize(image: ByteArray, mime: String): Flow<OcrEvent> = flowOf(OcrEvent.Failed(app.takt.domain.text.tr(reason)))
    override val privacyNote: String get() = app.takt.domain.text.tr(reason)
}

object NoFiles : PlatformFiles {
    override suspend fun pick(kind: PickKind, multiple: Boolean): List<PickedFile> = emptyList()
    override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean = false
    override suspend fun open(name: String, mime: String, bytes: ByteArray) {}
    override fun openUrl(url: String) {}
}

/** MIME type from a file name, for pickers that give no type. */
fun mimeFromName(name: String): String = when (name.substringAfterLast('.').lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "heic" -> "image/heic"
    "mp4" -> "video/mp4"
    "webm" -> "video/webm"
    "ogg" -> "video/ogg"
    "mov" -> "video/quicktime"
    "ics" -> "text/calendar"
    "m4a" -> "audio/mp4"
    "mp3" -> "audio/mpeg"
    "wav" -> "audio/wav"
    "aac" -> "audio/aac"
    "caf" -> "audio/x-caf"
    "oga", "opus" -> "audio/ogg"
    "aiff", "aif" -> "audio/aiff"
    else -> "application/octet-stream"
}

/** The device's own unlock (biometrics or code). */
interface AppLock {
    /** «Face ID», «Touch ID» or «код телефона». */
    fun label(): String
    fun available(): Boolean
    fun unlock(reason: String, done: (Boolean) -> Unit)
    /** Called when the app goes to the background, to close it again. */
    fun onLeave(action: () -> Unit)
}

/** Small secrets that should not sit in the plain settings file. */
interface SecretStore {
    fun read(name: String): String?
    /** null deletes. */
    fun write(name: String, value: String?)
}

/** Local notifications of the system. */
interface Reminders {
    /** Asks the system once; later calls return the current answer. */
    suspend fun allow(): Boolean
    /** Whether the person allowed notifications (false before asking). */
    suspend fun allowed(): Boolean
    /** Replaces every pending reminder of the app with [items]. */
    fun replace(items: List<app.takt.logic.Reminder>)
}

/** An event of another calendar, shown read-only next to Takt's own. */
data class ForeignEvent(
    val title: String,
    val startMinute: Int?,
    val durationMin: Int,
    val calendar: String,
    /** 0xRRGGBB of the calendar. */
    val color: Long,
)

/** The system calendar store: every account the phone has (iCloud, Google, Exchange). */
interface SystemCalendar {
    /** «Календарь iPhone». */
    val label: String
    fun allowed(): Boolean
    suspend fun allow(): Boolean
    fun events(day: kotlinx.datetime.LocalDate, zone: String): List<ForeignEvent>
    /** Adds the event to the default calendar; returns that calendar's name, or null with an error text thrown. */
    suspend fun add(e: app.takt.domain.model.TaktEvent): String
    /** Two-way sync with a «Такт» calendar on the phone; null where the platform cannot. */
    val sync: CalendarSync? get() = null
}

/** An item of the phone's «Такт» calendar, in the device's time zone. [startMinute] is null for all-day. */
data class SysEvent(
    val id: String,
    val title: String,
    val date: kotlinx.datetime.LocalDate,
    val startMinute: Int?,
    val durationMin: Int,
    val note: String = "",
)

/** The phone side of the two-way sync (see logic/CalSync). Calls are quick and local (EventKit). */
interface CalendarSync {
    /** Finds or creates the «Такт» calendar; returns its id, or null when it cannot. */
    fun prepare(): String?
    fun list(calendarId: String, from: kotlinx.datetime.LocalDate, to: kotlinx.datetime.LocalDate, zone: String): List<SysEvent>
    fun get(id: String, zone: String): SysEvent?
    /** Creates ([id] null) or updates the item; returns its id, or null when that failed. */
    fun save(calendarId: String, id: String?, e: app.takt.domain.model.TaktEvent, zone: String): String?
    fun remove(id: String)
}

/** A product of «Такт Плюс» as the store describes it, price already in the person's currency. */
data class StoreProduct(
    val id: String,
    val title: String,
    val price: String,
    /** "month", "year" or "" for a one-time purchase. */
    val period: String,
    /** Days of the free trial a new subscriber gets; 0 for none. */
    val trialDays: Int = 0,
)

enum class BuyResult { Bought, Cancelled, Pending, Failed }

/** The App Store: products, purchase, restore, and what the person owns now. */
interface Store {
    suspend fun products(ids: List<String>): List<StoreProduct>
    suspend fun buy(id: String): BuyResult
    /** Ids the person owns now (active subscriptions and one-time purchases). */
    suspend fun owned(): Set<String>
    /** Asks the App Store for this Apple ID's purchases again; returns what is owned then. */
    suspend fun restore(): Set<String>
    /** Purchases that arrive later: renewals, Ask to Buy, a purchase made on another device. */
    fun listen(onChange: (Set<String>) -> Unit) {}
    /** The system's «Оцените приложение» (the App Store decides whether to show it; at most three times a year). */
    fun askForReview() {}
}

/** A Live Activity of the event going on now; [show] with null ends it. */
interface LiveActivity {
    fun available(): Boolean
    fun show(card: app.takt.logic.NowCard?)
    /** The «Последняя встреча» Home Screen widget (iOS, paid builds); null when there is no meeting. */
    fun lastMeeting(glance: MeetingGlance?) {}
}

/** The last meeting as the widget shows it; the text is ready, in the app's language. */
data class MeetingGlance(val title: String, val date: String, val line: String, val tasks: String, val eventId: String)

/** Phrases arriving from outside the app. */
fun interface Inbox {
    fun listen(onText: (String) -> Unit)

    /** Calendar files opened with Takt (an invitation from a friend). */
    fun listenFiles(onFile: (String, ByteArray) -> Unit) {}

    /** A tapped notification: «event:<id>», «day:<date>» or «page:<date>». */
    fun listenOpen(onTarget: (String) -> Unit) {}
}

/** A canvas for Apple Pencil shown over the app; [open] gives the drawing as PNG, or null if closed without one. */
interface PencilPad {
    fun available(): Boolean
    fun open(title: String, onDone: (ByteArray?) -> Unit)
}
