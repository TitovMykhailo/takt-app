package app.takt.domain.contracts

import app.takt.domain.text.tr

import app.takt.domain.model.TaktEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/** Speech to text. Permission is requested only when [listen] is collected, i.e. after the person taps the microphone. */
interface SpeechRecognizer {
    /** Whether recording can work here at all, with the reason when it cannot. */
    fun availability(): Availability

    /** Hot recording session: emits partial and final text; cancelling the collection aborts recording. */
    fun listen(locale: String = "ru-RU"): Flow<SpeechEvent>

    /** Stops recording and lets the flow emit the last result and complete. */
    fun stop()

    /** True when audio may leave the device (e.g. a browser's cloud service); the screen says so. */
    val sendsAudioOffDevice: Boolean
}

sealed interface SpeechEvent {
    data object Listening : SpeechEvent
    data class Partial(val text: String) : SpeechEvent
    data class Final(val text: String) : SpeechEvent
    data class Failed(val error: SpeechError) : SpeechEvent
}

enum class SpeechError(private val ru: String) {

    Denied("Нет доступа к микрофону."),
    NoSpeech("Речь не слышна."),
    Network("Сервис речи недоступен."),
    Unavailable("Запись речи здесь недоступна."),
    /** Mac: recording a call needs «Запись экрана и системного звука». */
    ScreenDenied("Нет доступа к звуку компьютера: Системные настройки → Конфиденциальность и безопасность → Запись экрана и системного звука → включи «Такт», потом открой его заново."),
    /** A sound file the system cannot read (Telegram's .oga, for one). */
    BadFile("Этот файл не читается. Подойдут m4a, mp3, wav и записи Диктофона."),
    Other("Не удалось распознать речь.");

    val message: String get() = tr(ru)
}

sealed interface Availability {
    data object Available : Availability
    data class Unavailable(val reason: String) : Availability
}

/** Printed Russian text from a photo. */
/**
 * A long recording for meetings: the sound goes to a file while the text comes in pieces (about one a minute),
 * so an hour-long talk works in Russian, Ukrainian and English alike.
 */
interface MeetingRecorder {
    fun availability(): Availability
    /** True when the speech service of the platform gets the sound (the screen says so). */
    val sendsAudioOffDevice: Boolean
    /** Recording until [stop]; cancelling the collection throws the recording away. */
    fun record(locale: String): Flow<MeetingEvent>
    fun pause()
    fun resume()
    /** Ends the recording: the last piece, then [MeetingEvent.Audio], then the flow completes. */
    fun stop()

    /** True when [transcribe] works here. */
    val transcribesFiles: Boolean get() = false

    /**
     * Text from a sound file (a saved meeting, a voice memo, a Telegram voice note saved as a file):
     * [MeetingEvent.Piece] and [MeetingEvent.Progress], then the flow completes; [MeetingEvent.Failed] when it cannot.
     * Cancelling the collection stops the work.
     */
    fun transcribe(bytes: ByteArray, name: String, locale: String): Flow<MeetingEvent> = kotlinx.coroutines.flow.emptyFlow()
}

/** Plays one sound file of a meeting from any second (a transcript line starts it there). */
interface SoundPlayer {
    /** Loads a sound file; its length in seconds, or null when it cannot be played here. */
    suspend fun load(bytes: ByteArray, name: String): Double?
    fun play(fromSecond: Double, rate: Float)
    fun pause()
    /** Seconds from the start of the loaded file. */
    fun position(): Double
    fun isPlaying(): Boolean
    fun close()
}

sealed interface MeetingEvent {
    data object Started : MeetingEvent
    /** What is being said now (not final). */
    data class Partial(val text: String) : MeetingEvent
    /** A finished piece of text, [at] seconds from the start. */
    data class Piece(val at: Int, val text: String) : MeetingEvent
    /** Loudness 0..1 for the wave, a few times a second. */
    data class Level(val value: Float) : MeetingEvent
    data class Audio(val bytes: ByteArray, val mime: String, val seconds: Int) : MeetingEvent
    /** A sound file being read: [done] of [total] seconds. */
    data class Progress(val done: Int, val total: Int) : MeetingEvent
    data class Failed(val error: SpeechError) : MeetingEvent
}

interface TextRecognizer {
    fun availability(): Availability

    /** Emits progress 0..1, then exactly one [OcrEvent.Done] or [OcrEvent.Failed]. */
    fun recognize(image: ByteArray, mime: String): Flow<OcrEvent>

    /** Short honest note for the screen: where processing happens and what is downloaded. */
    val privacyNote: String
}

sealed interface OcrEvent {
    data class Progress(val fraction: Float, val label: String) : OcrEvent
    data class Done(val text: String) : OcrEvent
    data class Failed(val message: String) : OcrEvent
}

/** Finds time for flexible tasks without moving fixed events. Pure and deterministic. */
interface DayPlanner {
    fun propose(request: PlanRequest): PlanProposal
}

/**
 * [fixed] are events with time on [date] (they never move). [tasks] are the selected events without time, in order.
 * [dayStartMinute]/[dayEndMinute] bound the search; [gapMin] is the break kept around every event;
 * [preferLate] searches from the end of the day. [nowMinute] is set when [date] is today: nothing is placed before it.
 */
data class PlanRequest(
    val date: LocalDate,
    val fixed: List<TaktEvent>,
    val tasks: List<TaktEvent>,
    val dayStartMinute: Int,
    val dayEndMinute: Int,
    val gapMin: Int,
    val preferLate: Boolean,
    val nowMinute: Int? = null,
    /**
     * Spread the tasks over the day (the default for a spoken plan) instead of packing them into the first windows:
     * a person gets breathing room, and errands do not all land at 9:00.
     */
    val spread: Boolean = false,
    /** «после него»: a task that should start right after this minute (the end of the event it follows). */
    val notBefore: Map<String, Int> = emptyMap(),
    /** «после него»: a task (key) that starts after another task or event (value) ends. */
    val follows: Map<String, String> = emptyMap(),
    /** «до 18:00», «до обеда»: a task that must end by this minute. */
    val notAfter: Map<String, Int> = emptyMap(),
)

/** [reason] is the concrete note under a suggestion («После «Обед», перерыв 10 мин»). */
data class PlannedSlot(val eventId: String, val startMinute: Int, val reason: String = "")

/** [placed] in task order; [unplaced] ids did not fit; [explanation] is one concrete sentence for the screen. */
data class PlanProposal(
    val placed: List<PlannedSlot>,
    val unplaced: List<String>,
    val explanation: String,
)

/** Light haptic feedback on main actions and on marking an event done. */
interface Haptics {
    fun light()
    fun success()
}

/** A file chosen by the person. */
class PickedFile(val name: String, val mime: String, val bytes: ByteArray) {
    val size: Long get() = bytes.size.toLong()
}

enum class PickKind { Photo, PhotosAndVideos, StickerImage, Calendar, Audio, Backup }

/** System pickers, saving and opening. Every call starts from a tap. */
interface PlatformFiles {
    /** Photo uses the camera or the gallery where the platform offers both behind one system choice. */
    suspend fun pick(kind: PickKind, multiple: Boolean): List<PickedFile>

    /** Saves or shares a generated file; returns false when the person cancelled. */
    suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean

    /** Opens a stored file in the system viewer (video with standard controls). */
    suspend fun open(name: String, mime: String, bytes: ByteArray)

    /** Opens an http(s) link in the browser. */
    fun openUrl(url: String)

    /** True where [share] shows the system share sheet with text and a file together (iOS). */
    val sharesText: Boolean get() = false

    /** Shares a message with a file (an invitation); elsewhere only the file is saved. */
    suspend fun share(text: String, fileName: String, mime: String, bytes: ByteArray): Boolean = save(fileName, mime, bytes)
}

/**
 * Confirmation alert: title, text, the main action on top and the safe action below it with focus.
 * Native on iOS and Android; the shared Compose alert on desktop and web.
 */
interface AlertPresenter {
    suspend fun confirm(title: String, text: String, confirmLabel: String, safeLabel: String = tr("Изменить время")): Boolean

    /**
     * Three answers: [primary] (0, the safe way out, on top), [secondary] (1) and [cancel] (null; also Escape and Back).
     * Used for a busy time: «Поставить на 11:40» / «Оставить оба» / «Изменить время».
     */
    suspend fun choose(title: String, text: String, primary: String, secondary: String, cancel: String): Int?
}
