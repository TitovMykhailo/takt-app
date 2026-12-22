package app.takt.platform

import platform.Foundation.preferredLanguages
import androidx.compose.ui.window.ComposeUIViewController
import app.takt.Appearance
import app.takt.TaktApp
import app.takt.data.createPlatformStorage
import app.takt.data.toByteArray
import app.takt.data.toNSData
import app.takt.domain.contracts.AlertPresenter
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.OcrEvent
import app.takt.domain.contracts.PickKind
import app.takt.domain.contracts.PickedFile
import app.takt.domain.contracts.PlatformFiles
import app.takt.domain.contracts.SpeechError
import app.takt.domain.contracts.SpeechEvent
import app.takt.domain.contracts.SpeechRecognizer
import app.takt.domain.contracts.TextRecognizer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.UIKit.UIAccessibilityDarkerSystemColorsEnabled
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAlertAction
import platform.UIKit.UIAlertActionStyleCancel
import platform.UIKit.UIAlertActionStyleDefault
import platform.UIKit.UIAlertController
import platform.UIKit.UIAlertControllerStyleAlert
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import kotlin.coroutines.resume

/*
 * Swift owns the Apple frameworks that need delegates (Speech, Vision, the pickers): it implements these
 * protocols in iosApp and passes them to [MainViewController]. Everything else stays in Kotlin.
 */

/** SFSpeechRecognizer for the locale (ru-RU or en-US) with `requiresOnDeviceRecognition` when the device supports it. Errors: see [SpeechErrorCode]. */
interface IosSpeechBridge {
    fun isAvailable(locale: String): Boolean
    fun isOnDevice(locale: String): Boolean
    fun start(locale: String, onPartial: (String) -> Unit, onFinal: (String) -> Unit, onError: (Int) -> Unit)
    fun stop()
    fun cancel()
}

/** Codes passed from Swift to [IosSpeechBridge.start]'s onError. */
object SpeechErrorCode {
    const val DENIED = 1
    const val NO_SPEECH = 2
    const val NETWORK = 3
    const val UNAVAILABLE = 4
    const val OTHER = 5
}

/** Vision text recognition ru-RU, on device. */
interface IosOcrBridge {
    fun recognize(data: NSData, onProgress: (Double) -> Unit, onDone: (String) -> Unit, onError: (String) -> Unit)
}

/**
 * Apple's on-device model (Foundation Models, iOS 26 with Apple Intelligence). [unavailableReason] is null when it
 * can answer. [respond] calls back once with the JSON answer (see ModelAnswer) or an error text.
 */
interface IosModelBridge {
    fun unavailableReason(): String?
    fun respond(instructions: String, prompt: String, onDone: (String?, String?) -> Unit)
}

private class IosModel(private val b: IosModelBridge) : app.takt.domain.contracts.LanguageModel {
    override val name: String = "Apple Intelligence"
    override val onDevice: Boolean = true
    override fun availability(): Availability = b.unavailableReason()?.let { Availability.Unavailable(app.takt.domain.text.tr(it)) } ?: Availability.Available
    override suspend fun answer(instructions: String, prompt: String): String = suspendCancellableCoroutine { c ->
        b.respond(instructions, prompt) { json, error ->
            if (!c.isActive) return@respond
            if (json != null) c.resume(json) else c.resumeWith(Result.failure(IllegalStateException(error ?: "model failed")))
        }
    }
}

/** LocalAuthentication (Face ID / Touch ID / code) and the Keychain, from Swift. */
interface IosSecurityBridge {
    /** «Face ID», «Touch ID» or «код телефона»; null when the phone has no code set. */
    fun lockLabel(): String?
    fun authenticate(reason: String, done: (Boolean) -> Unit)
    fun onBackground(action: () -> Unit)
    fun readSecret(name: String): String?
    fun writeSecret(name: String, value: String?)
}

private class IosLock(private val b: IosSecurityBridge) : AppLock {
    override fun label(): String = app.takt.domain.text.tr(b.lockLabel() ?: "код телефона")
    override fun available(): Boolean = b.lockLabel() != null
    override fun unlock(reason: String, done: (Boolean) -> Unit) = b.authenticate(reason, done)
    override fun onLeave(action: () -> Unit) = b.onBackground(action)
}

private class IosSecrets(private val b: IosSecurityBridge) : SecretStore {
    override fun read(name: String): String? = b.readSecret(name)
    override fun write(name: String, value: String?) = b.writeSecret(name, value)
}

/** A file from a Swift picker. */
class IosPickedFile(val name: String, val mime: String, val data: NSData)

/** Pickers and the share sheet. kind: 0 photo (camera or library), 1 photos and videos, 2 sticker image, 3 calendar. */
interface IosFilesBridge {
    fun pick(kind: Int, multiple: Boolean, onResult: (List<IosPickedFile>) -> Unit)
    fun save(name: String, mime: String, data: NSData, onResult: (Boolean) -> Unit)
    fun open(name: String, mime: String, data: NSData)
    fun hasCamera(): Boolean
    /** The share sheet with a message and a file together (an invitation). */
    fun share(text: String, name: String, data: NSData, onResult: (Boolean) -> Unit)
}

private class IosSpeech(private val b: IosSpeechBridge) : SpeechRecognizer {
    override val sendsAudioOffDevice: Boolean get() = !b.isOnDevice(app.takt.domain.text.Lang.speechLocale)
    override fun availability(): Availability =
        if (b.isAvailable(app.takt.domain.text.Lang.speechLocale)) Availability.Available
        else Availability.Unavailable(app.takt.domain.text.tr("Распознавание речи на этом устройстве недоступно. Введи фразу в поле."))

    override fun listen(locale: String): Flow<SpeechEvent> = callbackFlow {
        trySend(SpeechEvent.Listening)
        b.start(
            locale,
            onPartial = { trySend(SpeechEvent.Partial(it)) },
            onFinal = { trySend(SpeechEvent.Final(it)); close() },
            onError = { code ->
                trySend(
                    SpeechEvent.Failed(
                        when (code) {
                            SpeechErrorCode.DENIED -> SpeechError.Denied
                            SpeechErrorCode.NO_SPEECH -> SpeechError.NoSpeech
                            SpeechErrorCode.NETWORK -> SpeechError.Network
                            SpeechErrorCode.UNAVAILABLE -> SpeechError.Unavailable
                            else -> SpeechError.Other
                        },
                    ),
                )
                close()
            },
        )
        awaitClose { b.cancel() }
    }

    override fun stop() = b.stop()
}

/** Long recording with text in pieces (MeetingBridge.swift): the sound to an .m4a file, the text about once a minute. */
interface IosMeetingBridge {
    fun isAvailable(locale: String): Boolean
    fun isOnDevice(locale: String): Boolean
    fun start(locale: String, onPartial: (String) -> Unit, onPiece: (String, Int) -> Unit, onLevel: (Float) -> Unit, onError: (Int) -> Unit)
    fun pause()
    fun resume()
    /** Ends the recording; [onDone] gets the file and its length in seconds after the last piece. */
    fun stop(onDone: (NSData?, Int) -> Unit)
    fun cancel()
    /** A sound file to text; [onFileDone] gets 0 when done, 1 not allowed, 4 no recogniser, 5 unreadable. */
    fun transcribeFile(data: NSData, name: String, locale: String, onFilePiece: (String, Int) -> Unit, onFileProgress: (Int, Int) -> Unit, onFileDone: (Int) -> Unit)
    fun stopTranscribing()
    /** The meeting player: the file's length in seconds, or a negative number when it cannot be played. */
    fun loadSound(data: NSData): Double
    fun playSound(from: Double, rate: Float)
    fun pauseSound()
    fun soundPosition(): Double
    fun soundPlaying(): Boolean
    fun closeSound()
}

/** The Apple Pencil canvas (PencilBridge.swift): a PNG of the page, or null when closed empty. */
/**
 * llama.cpp with an open model (Qwen 2.5) that reads Russian and Ukrainian. [unsupportedReason] is null on phones
 * that can run it; [isDownloaded] tells whether the model file is on the phone. [complete] calls back once with
 * the text or an error.
 */
interface IosPhoneAiBridge {
    fun unsupportedReason(): String?
    fun isDownloaded(): Boolean
    fun megabytes(): Int
    fun download(onProgress: (Double) -> Unit, onFinished: (String?) -> Unit)
    fun cancel()
    fun remove()
    fun complete(system: String, prompt: String, maxTokens: Int, json: Boolean, onDone: (String?, String?) -> Unit)
}

private class IosPhoneAi(private val b: IosPhoneAiBridge) : app.takt.domain.contracts.PhoneAi {
    override val name: String = "Qwen 2.5"
    override val megabytes: Int get() = b.megabytes()
    private var progress: Float? = null

    override fun state(): app.takt.domain.contracts.PhoneAiState {
        b.unsupportedReason()?.let { return app.takt.domain.contracts.PhoneAiState.Unsupported(app.takt.domain.text.tr(it)) }
        progress?.let { return app.takt.domain.contracts.PhoneAiState.Downloading(it) }
        return if (b.isDownloaded()) app.takt.domain.contracts.PhoneAiState.Ready else app.takt.domain.contracts.PhoneAiState.Missing
    }

    override fun download(onProgress: (Float) -> Unit, onDone: (String?) -> Unit) {
        progress = 0f
        b.download({ f -> progress = f.toFloat(); onProgress(f.toFloat()) }) { err ->
            progress = null
            onDone(err?.let { app.takt.domain.text.tr(it) })
        }
    }

    override fun cancel() { b.cancel(); progress = null }
    override fun remove() = b.remove()

    override suspend fun complete(system: String, prompt: String, maxTokens: Int, json: Boolean): String = suspendCancellableCoroutine { c ->
        b.complete(system, prompt, maxTokens, json) { text, error ->
            if (!c.isActive) return@complete
            if (text != null) c.resume(text) else c.resumeWith(Result.failure(IllegalStateException(error ?: "model failed")))
        }
    }
}

interface IosPencilBridge {
    fun isAvailable(): Boolean
    fun open(title: String, onDone: (NSData?) -> Unit)
}

private class IosMeeting(private val b: IosMeetingBridge) : app.takt.domain.contracts.MeetingRecorder {
    override val sendsAudioOffDevice: Boolean get() = !b.isOnDevice(app.takt.domain.text.Lang.speechLocale)
    override fun availability(): Availability =
        if (b.isAvailable(app.takt.domain.text.Lang.speechLocale)) Availability.Available
        else Availability.Unavailable(app.takt.domain.text.tr("Распознавание речи на этом устройстве недоступно."))

    override fun record(locale: String): Flow<app.takt.domain.contracts.MeetingEvent> = callbackFlow {
        var stopped = false
        trySend(app.takt.domain.contracts.MeetingEvent.Started)
        b.start(
            locale,
            onPartial = { trySend(app.takt.domain.contracts.MeetingEvent.Partial(it)) },
            onPiece = { text, at -> trySend(app.takt.domain.contracts.MeetingEvent.Piece(at, text)) },
            onLevel = { trySend(app.takt.domain.contracts.MeetingEvent.Level(it)) },
            onError = { code ->
                trySend(app.takt.domain.contracts.MeetingEvent.Failed(if (code == SpeechErrorCode.DENIED) SpeechError.Denied else SpeechError.Unavailable))
                stopped = true
                close()
            },
        )
        stopSignal = {
            b.stop { data, seconds ->
                stopped = true
                if (data != null) trySend(app.takt.domain.contracts.MeetingEvent.Audio(data.toByteArray(), "audio/mp4", seconds))
                close()
            }
        }
        awaitClose { if (!stopped) b.cancel(); stopSignal = null }
    }

    private var stopSignal: (() -> Unit)? = null
    override fun pause() = b.pause()
    override fun resume() = b.resume()
    override fun stop() { stopSignal?.invoke() }

    override val transcribesFiles: Boolean get() = true

    override fun transcribe(bytes: ByteArray, name: String, locale: String): Flow<app.takt.domain.contracts.MeetingEvent> = callbackFlow {
        var done = false
        b.transcribeFile(
            bytes.toNSData(), name, locale,
            onFilePiece = { text, at -> trySend(app.takt.domain.contracts.MeetingEvent.Piece(at, text)) },
            onFileProgress = { d, total -> trySend(app.takt.domain.contracts.MeetingEvent.Progress(d, total)) },
            onFileDone = { code ->
                done = true
                fileError(code)?.let { trySend(app.takt.domain.contracts.MeetingEvent.Failed(it)) }
                close()
            },
        )
        awaitClose { if (!done) b.stopTranscribing() }
    }
}

private class IosOcr(private val b: IosOcrBridge) : TextRecognizer {
    override val privacyNote get() = app.takt.domain.text.tr("Текст распознаётся на этом устройстве средствами iOS, снимок никуда не отправляется.")
    override fun availability(): Availability = Availability.Available
    override fun recognize(image: ByteArray, mime: String): Flow<OcrEvent> = callbackFlow {
        trySend(OcrEvent.Progress(0f, app.takt.domain.text.tr("Распознаю текст…")))
        b.recognize(
            image.toNSData(),
            onProgress = { p -> trySend(OcrEvent.Progress(p.toFloat(), app.takt.domain.text.tr("Распознано {0} %", (p * 100).toInt()))) },
            onDone = { trySend(OcrEvent.Done(it)); close() },
            onError = { trySend(OcrEvent.Failed(app.takt.domain.text.tr(it))); close() },
        )
        awaitClose { }
    }
}

private class IosFiles(private val b: IosFilesBridge) : PlatformFiles {
    override suspend fun pick(kind: PickKind, multiple: Boolean): List<PickedFile> = suspendCancellableCoroutine { c ->
        b.pick(kind.ordinal, multiple) { list ->
            if (c.isActive) c.resume(list.map { PickedFile(it.name, it.mime.ifBlank { mimeFromName(it.name) }, it.data.toByteArray()) })
        }
    }

    override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean = suspendCancellableCoroutine { c ->
        b.save(suggestedName, mime, bytes.toNSData()) { if (c.isActive) c.resume(it) }
    }

    override suspend fun open(name: String, mime: String, bytes: ByteArray) = b.open(name, mime, bytes.toNSData())

    override val sharesText: Boolean = true

    override suspend fun share(text: String, fileName: String, mime: String, bytes: ByteArray): Boolean = suspendCancellableCoroutine { c ->
        b.share(text, fileName, bytes.toNSData()) { if (c.isActive) c.resume(it) }
    }

    override fun openUrl(url: String) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return
        val u = NSURL.URLWithString(url) ?: return
        UIApplication.sharedApplication.openURL(u, options = emptyMap<Any?, Any>(), completionHandler = null)
    }
}

private fun topController(): UIViewController? {
    var vc = UIApplication.sharedApplication.keyWindow?.rootViewController
    while (vc?.presentedViewController != null) vc = vc.presentedViewController
    return vc
}

internal fun fileError(code: Int): SpeechError? = when (code) {
    0 -> null
    1 -> SpeechError.Denied
    4 -> SpeechError.Unavailable
    5 -> SpeechError.BadFile
    else -> SpeechError.Other
}

/** UIAlertController: the main action and the safe one (preferred, so it is bold and gets focus). */
private object IosAlert : AlertPresenter {
    override suspend fun confirm(title: String, text: String, confirmLabel: String, safeLabel: String): Boolean =
        suspendCancellableCoroutine { c ->
            val alert = UIAlertController.alertControllerWithTitle(title, text, UIAlertControllerStyleAlert)
            alert.addAction(UIAlertAction.actionWithTitle(confirmLabel, UIAlertActionStyleDefault) { if (c.isActive) c.resume(true) })
            val safe = UIAlertAction.actionWithTitle(safeLabel, UIAlertActionStyleCancel) { if (c.isActive) c.resume(false) }
            alert.addAction(safe)
            alert.preferredAction = safe
            val top = topController()
            if (top == null) c.resume(false) else top.presentViewController(alert, animated = true, completion = null)
            c.invokeOnCancellation { alert.dismissViewControllerAnimated(true, null) }
        }

    override suspend fun choose(title: String, text: String, primary: String, secondary: String, cancel: String): Int? =
        suspendCancellableCoroutine { c ->
            val alert = UIAlertController.alertControllerWithTitle(title, text, UIAlertControllerStyleAlert)
            val main = UIAlertAction.actionWithTitle(primary, UIAlertActionStyleDefault) { if (c.isActive) c.resume(0) }
            alert.addAction(main)
            alert.addAction(UIAlertAction.actionWithTitle(secondary, UIAlertActionStyleDefault) { if (c.isActive) c.resume(1) })
            alert.addAction(UIAlertAction.actionWithTitle(cancel, UIAlertActionStyleCancel) { if (c.isActive) c.resume(null) })
            alert.preferredAction = main
            val top = topController()
            if (top == null) c.resume(null) else top.presentViewController(alert, animated = true, completion = null)
            c.invokeOnCancellation { alert.dismissViewControllerAnimated(true, null) }
        }
}

/** Entry point for Swift: `IosKt.MainViewController(speech:ocr:files:model:security:calendar:links:live:store:meeting:pencil:phoneAi:cloud:demo:)`. */
@Suppress("FunctionName", "unused")
fun MainViewController(
    speech: IosSpeechBridge, ocr: IosOcrBridge, files: IosFilesBridge, model: IosModelBridge, security: IosSecurityBridge,
    calendar: IosCalendarBridge, links: IosLinkBridge, live: IosLiveBridge, store: IosStoreBridge,
    meeting: IosMeetingBridge, pencil: IosPencilBridge, phoneAi: IosPhoneAiBridge, cloud: IosCloudBridge, demo: Boolean,
): UIViewController {
    val services = PlatformServices(
        storage = createPlatformStorage(),
        speech = IosSpeech(speech),
        ocr = IosOcr(ocr),
        files = IosFiles(files),
        systemLanguage = (platform.Foundation.NSLocale.preferredLanguages.firstOrNull() as? String) ?: "ru",
        nativeAlert = IosAlert,
        hasCamera = files.hasCamera(),
        localModel = IosModel(model),
        lock = IosLock(security),
        sound = IosSound,
        reminders = IosReminders,
        secrets = IosSecrets(security),
        deviceName = platform.UIKit.UIDevice.currentDevice.model, // «iPhone» / «iPad»: the person's own device name needs a special permission
        platformId = "ios",
        systemCalendar = IosCalendar(calendar),
        store = IosStore(store),
        meeting = IosMeeting(meeting),
        player = object : app.takt.domain.contracts.SoundPlayer {
            override suspend fun load(bytes: ByteArray, name: String): Double? = meeting.loadSound(bytes.toNSData()).takeIf { it >= 0 }
            override fun play(fromSecond: Double, rate: Float) = meeting.playSound(fromSecond, rate)
            override fun pause() = meeting.pauseSound()
            override fun position() = meeting.soundPosition()
            override fun isPlaying() = meeting.soundPlaying()
            override fun close() = meeting.closeSound()
        },
        phoneAi = IosPhoneAi(phoneAi),
        screenAwake = { on -> platform.UIKit.UIApplication.sharedApplication.idleTimerDisabled = on },
        pencil = object : PencilPad {
            override fun available() = pencil.isAvailable()
            override fun open(title: String, onDone: (ByteArray?) -> Unit) = pencil.open(title) { onDone(it?.toByteArray()) }
        },
        cloud = if (demo) null else IosCloud(cloud),
        liveActivity = object : LiveActivity {
            override fun available() = live.isAvailable()
            override fun show(card: app.takt.logic.NowCard?) {
                if (card == null) live.end()
                else live.show(card.title, card.symbol, card.start.toDouble(), card.end.toDouble(), card.color, card.next, card.recording)
            }
            override fun lastMeeting(glance: MeetingGlance?) {
                if (glance == null) live.clearLastMeeting() else live.showLastMeeting(glance.title, glance.date, glance.line, glance.tasks, glance.eventId)
            }
        },
        inbox = object : Inbox {
            override fun listen(onText: (String) -> Unit) = links.listen(onText)
            override fun listenFiles(onFile: (String, ByteArray) -> Unit) = links.listenFiles { name, data -> onFile(name, data.toByteArray()) }
            override fun listenOpen(onTarget: (String) -> Unit) = links.listenOpen(onTarget)
        },
        hasShortcuts = true,
    )
    return ComposeUIViewController {
        TaktApp(
            services,
            demo = demo,
            appearance = Appearance(highContrast = UIAccessibilityDarkerSystemColorsEnabled(), reduceMotion = UIAccessibilityIsReduceMotionEnabled()),
        )
    }
}
