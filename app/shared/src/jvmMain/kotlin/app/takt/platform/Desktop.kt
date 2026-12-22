package app.takt.platform

import app.takt.domain.text.tr
import app.takt.data.createPlatformStorage
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.OcrEvent
import app.takt.domain.contracts.PickKind
import app.takt.domain.contracts.PickedFile
import app.takt.domain.contracts.PlatformFiles
import app.takt.domain.contracts.TextRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Services of the desktop app (Windows, macOS, Linux). */
fun desktopServices(window: () -> Frame?): PlatformServices = desktopServices(window, WhisperMeeting.find())

private fun desktopServices(window: () -> Frame?, whisper: WhisperMeeting?): PlatformServices = PlatformServices(
    storage = createPlatformStorage(),
    systemLanguage = java.util.Locale.getDefault().toLanguageTag(),
    // Windows: phrases and meetings through whisper.cpp from the installer; the model downloads once.
    speech = whisper?.speech ?: NoSpeech(
        "На компьютере запись речи не поддерживается: в системе нет локального распознавателя речи, доступного приложению без отправки звука в сеть. Введи фразу в поле — разбор работает так же.",
    ),
    ocr = TesseractOcr.detect() ?: NoOcr(
        "Распознавание текста на компьютере работает через программу Tesseract с русским словарём. Она не найдена, поэтому введи текст со снимка вручную.",
    ),
    files = DesktopFiles(window),
    keyboardFirst = true,
    secrets = DesktopSecrets(app.takt.data.appDataDir()),
    deviceName = desktopName(),
    platformId = System.getProperty("os.name").lowercase().let { if (it.startsWith("mac")) "macos" else if (it.contains("win")) "windows" else "linux" },
    sound = DesktopSound,
    mcpCommand = launcherPath(),
    // A Mac records meetings and calls (the sound of the computer and the microphone) with the bundled helper.
    meeting = MacCapture.find() ?: whisper,
    player = MacCapture.helper()?.let { MacPlayer(it) } ?: JvmPlayer().takeIf { !System.getProperty("os.name").startsWith("Mac") },
)

/** Files through the system dialog; attachments open in the system viewer or player. */
class DesktopFiles(private val window: () -> Frame?) : PlatformFiles {
    private val exts = mapOf(
        PickKind.Photo to listOf("png", "jpg", "jpeg", "webp", "gif", "heic"),
        PickKind.StickerImage to listOf("png", "jpg", "jpeg", "webp"),
        PickKind.PhotosAndVideos to listOf("png", "jpg", "jpeg", "webp", "gif", "mp4", "webm", "ogg", "mov"),
        PickKind.Calendar to listOf("ics"),
        PickKind.Backup to listOf("json"),
        PickKind.Audio to listOf("m4a", "mp3", "wav", "aac", "caf", "aiff", "aif", "mp4", "mov"),
    )

    override suspend fun pick(kind: PickKind, multiple: Boolean): List<PickedFile> {
        val allowed = exts.getValue(kind)
        val files = withContext(Dispatchers.Main) {
            val d = FileDialog(window(), if (kind == PickKind.Calendar) tr("Выбери файл .ics") else tr("Выбери файл"), FileDialog.LOAD)
            d.isMultipleMode = multiple
            d.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in allowed }
            if (System.getProperty("os.name").startsWith("Windows")) d.file = allowed.joinToString(";") { "*.$it" }
            d.isVisible = true
            d.files.toList()
        }
        return withContext(Dispatchers.IO) {
            files.filter { it.isFile }.map { f -> PickedFile(f.name, mimeFromName(f.name), f.readBytes()) }
        }
    }

    override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean {
        val target = withContext(Dispatchers.Main) {
            val d = FileDialog(window(), tr("Сохранить"), FileDialog.SAVE)
            d.file = suggestedName
            d.isVisible = true
            if (d.file == null) null else File(d.directory, d.file)
        } ?: return false
        return withContext(Dispatchers.IO) { runCatching { target.writeBytes(bytes) }.isSuccess }
    }

    override suspend fun open(name: String, mime: String, bytes: ByteArray) {
        withContext(Dispatchers.IO) {
            val dir = Files.createTempDirectory("takt").toFile().apply { deleteOnExit() }
            val f = File(dir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_")).apply { writeBytes(bytes); deleteOnExit() }
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(f)
        }
    }

    override fun openUrl(url: String) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return
        runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url)) }
    }
}

/** OCR through the local `tesseract` program with the Russian language pack; the image never leaves the computer. */
class TesseractOcr private constructor(private val exe: String) : TextRecognizer {
    override val privacyNote get() = tr("Снимок распознаётся на этом компьютере программой Tesseract и никуда не отправляется.")
    override fun availability(): Availability = Availability.Available

    override fun recognize(image: ByteArray, mime: String): Flow<OcrEvent> = flow {
        emit(OcrEvent.Progress(0.1f, tr("Распознаю текст на компьютере…")))
        val input = File.createTempFile("takt-ocr", "." + (mime.substringAfter('/').takeIf { it.length <= 4 } ?: "png"))
        try {
            input.writeBytes(image)
            val p = ProcessBuilder(exe, input.absolutePath, "stdout", "-l", "rus").redirectErrorStream(false).start()
            val text = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(120, TimeUnit.SECONDS)) { p.destroy(); emit(OcrEvent.Failed(tr("Распознавание заняло слишком много времени. Введи текст вручную."))); return@flow }
            if (p.exitValue() != 0) emit(OcrEvent.Failed(tr("Не удалось распознать снимок. Можно перепечатать текст вручную.")))
            else emit(OcrEvent.Done(text))
        } finally {
            input.delete()
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        /** Finds `tesseract` with the `rus` language installed, or returns null. */
        fun detect(): TesseractOcr? = runCatching {
            val candidates = listOf("tesseract", "/opt/homebrew/bin/tesseract", "/usr/local/bin/tesseract", "C:\\Program Files\\Tesseract-OCR\\tesseract.exe")
            candidates.firstNotNullOfOrNull { exe ->
                runCatching {
                    val p = ProcessBuilder(exe, "--list-langs").redirectErrorStream(true).start()
                    val out = p.inputStream.bufferedReader().readText()
                    p.waitFor(5, TimeUnit.SECONDS)
                    if (out.lineSequence().any { it.trim() == "rus" }) TesseractOcr(exe) else null
                }.getOrNull()
            }
        }.getOrNull()
    }
}

/** The installed app's own launcher (not a bare `java` during development), for the connector config. */
private fun launcherPath(): String? = runCatching { ProcessHandle.current().info().command().orElse(null) }.getOrNull()
    ?.takeUnless { it.endsWith("/java") || it.endsWith("\\java.exe") || it.endsWith("/java.exe") }

/** MCP over stdio: one JSON-RPC message per line. Logs go to stderr, so stdout carries only replies. */
fun runMcpStdio() = kotlinx.coroutines.runBlocking {
    val clock = app.takt.domain.time.SystemAppClock
    val repo = app.takt.data.CalendarRepository(app.takt.data.createPlatformStorage(), { clock.timeZone().id }, { app.takt.ui.screens.newId() })
    val mcp = app.takt.logic.TaktMcp(repo, clock, { app.takt.ui.screens.newId() })
    val out = java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8")
    val input = System.`in`.bufferedReader(Charsets.UTF_8)
    while (true) {
        val line = input.readLine() ?: break
        if (line.isBlank()) continue
        mcp.handle(line)?.let { out.println(it) }
    }
}

/** «MacBook — Mykhailo's MacBook Air» is too long: the computer's own name, or the system's. */
private fun desktopName(): String {
    val host = runCatching { java.net.InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrNull()?.takeIf { it.isNotBlank() && it != "localhost" }
    val os = System.getProperty("os.name").let { if (it.startsWith("Mac")) "Mac" else if (it.startsWith("Windows")) "Windows" else "Linux" }
    return host?.let { "$os ($it)" }?.take(60) ?: os
}
