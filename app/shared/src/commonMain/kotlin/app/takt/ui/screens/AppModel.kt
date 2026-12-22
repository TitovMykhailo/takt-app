package app.takt.ui.screens

import app.takt.domain.text.tr

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.takt.data.CalendarRepository
import app.takt.domain.contracts.AlertPresenter
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.EventSummary
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.contracts.OcrEvent
import app.takt.domain.contracts.PickKind
import app.takt.domain.contracts.PlanRequest
import app.takt.domain.contracts.SpeechEvent
import app.takt.domain.model.Attachment
import app.takt.domain.model.CalendarData
import app.takt.domain.model.CustomSticker
import app.takt.domain.model.Decal
import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.domain.time.Days
import app.takt.logic.Conflicts
import app.takt.logic.Ics
import app.takt.logic.PaperText
import app.takt.logic.Meetings
import app.takt.logic.Recurrence
import app.takt.logic.StickerOps
import app.takt.logic.Stats
import app.takt.logic.UsageLog
import app.takt.platform.PlatformServices
import app.takt.ui.components.BlobImages
import app.takt.ui.components.ToastState
import app.takt.ui.components.decodeImage
import app.takt.ui.nav.Navigator
import app.takt.ui.nav.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
fun newId(): String = Uuid.random().toString()

/** Editor draft: the event plus the raw text of the inputs, so nothing typed is lost on a child screen. */
@Immutable
@kotlinx.serialization.Serializable
data class EditorDraft(
    val event: TaktEvent,
    val isNew: Boolean,
    val title: String,
    val date: String,
    val start: String,
    val duration: String,
    val flexible: Boolean,
    val note: String,
    /** A new repeat for an event that is not in a series yet. */
    val repeat: app.takt.domain.model.Repeat? = null,
)

@Immutable
@kotlinx.serialization.Serializable
data class ReviewItem(
    val event: TaktEvent, val durationNamed: Boolean, val title: String, val date: String, val start: String, val duration: String,
    val repeat: app.takt.domain.model.Repeat? = null,
    /** The time was found by Takt in a free window, not said by the person («Предложенное время»). */
    val proposed: Boolean = false,
    /** The day was said, not just the one on screen: a late evening never moves such a task to tomorrow. */
    val dayNamed: Boolean = true,
    /** Today had no free window left, so Takt suggests tomorrow. */
    val movedToTomorrow: Boolean = false,
    /** «после него»: planned after the item before it. */
    val after: Boolean = false,
    /** «до 18:00»: must end by this minute. */
    val notAfter: Int? = null,
    /** -1 «срочно» first, 1 «если будет время» last, 0 in the order said. */
    val rank: Int = 0,
    /** «В половине седьмого»: the person picks 6:30 or 18:30 before saving; empty when the time is clear. */
    val choices: List<Int> = emptyList(),
    /** «Вечером»: only a part of the day was said; the time shown is a suggestion inside it. */
    val part: app.takt.domain.contracts.DayPart? = null,
    /** The said time is already behind for today: the person picks today, tomorrow, or another time ([choices] may add the evening). */
    val passed: Boolean = false,
    /** Where the length came from; everything but «said» is shown as an estimate. */
    val durationSource: app.takt.logic.Durations.Source = app.takt.logic.Durations.Source.Said,
    val durationLow: Int? = null,
    val durationHigh: Int? = null,
)

@Immutable
data class ReviewState(
    val items: List<ReviewItem> = emptyList(),
    /** Recolouring: the candidates (one or several) and the new colour. */
    val recolor: List<TaktEvent> = emptyList(),
    val recolorTo: EventColor = EventColor.Gray,
    /** A spoken change of an existing event and the events it may mean. */
    val edit: app.takt.domain.contracts.EditChange? = null,
    val editTargets: List<TaktEvent> = emptyList(),
    val chosen: String? = null,
    /** Friends met for the first time in an invitation; saved only if the invitation is accepted. */
    val newPeople: List<app.takt.domain.model.Person> = emptyList(),
    /** «Приглашение от …» */
    val from: String? = null,
    /** «Я задерживаюсь на час»: the proposed change of the day. */
    val replan: app.takt.logic.Replanner.Proposal? = null,
) {
    val isReplan: Boolean get() = replan != null
    val isRecolor: Boolean get() = recolor.isNotEmpty()
    val isEdit: Boolean get() = edit != null && editTargets.isNotEmpty()
}

@Immutable
data class ProposalItem(val event: TaktEvent, val start: Int, val reason: String, val checked: Boolean = true)

@Immutable
data class PlanState(
    val tasks: Set<String> = emptySet(),
    val from: String = "09:00",
    val to: String = "21:00",
    val gap: String = "10",
    val late: Boolean = false,
    val proposal: List<ProposalItem> = emptyList(),
    val unplaced: List<TaktEvent> = emptyList(),
    val explanation: String = "",
)

@Immutable
data class ImportPreview(val events: List<TaktEvent>, val duplicates: Int, val skipped: Int)

/** A backup picked to restore: what it holds, shown before anything is replaced. */
class BackupPreview(val restored: app.takt.logic.Backup.Restored, val summary: String)

class Photo(val bytes: ByteArray, val mime: String, val bitmap: ImageBitmap)

/**
 * The single place that changes the calendar. Screens read immutable state and call actions; the repository
 * applies each change as one transaction and returns a snapshot for undo.
 */
@Stable
private const val CLOUD_KEY = "cloud-key"
private const val MAX_PAGE_PHOTOS = 6

/** The id of the ready example meeting («Посмотреть пример»). */
private const val EXAMPLE_MEETING = "example-meeting"

class AppModel(
    val services: PlatformServices,
    val repo: CalendarRepository,
    val scope: CoroutineScope,
    val nav: Navigator,
    val toast: ToastState,
    val alert: AlertPresenter,
    val images: BlobImages,
) {
    private val clock = services.clock
    val data: StateFlow<CalendarData> get() = repo.data
    private val cal: CalendarData get() = repo.data.value

    /** The cloud key from the Keychain when the platform has one; otherwise it stays in settings. */
    private var secretKey by mutableStateOf<String?>(null)

    /** Cloud settings with the key filled in from wherever it is kept. */
    fun cloud(s: app.takt.domain.model.UserSettings = cal.settings): app.takt.domain.model.CloudAi =
        if (services.secrets != null) s.cloud.copy(key = secretKey ?: s.cloud.key) else s.cloud

    /** True while the app waits for Face ID / the code. */
    var locked by mutableStateOf(false)
        private set

    var unlocking by mutableStateOf(false)
        private set

    /** «Такт Плюс»: what the person owns, the products with prices (null until asked), a purchase in progress. */
    var plusOwned by mutableStateOf<Set<String>>(emptySet())
        private set
    var plusProducts by mutableStateOf<List<app.takt.platform.StoreProduct>?>(null)
        private set
    var plusBusy by mutableStateOf(false)
        private set
    private var liveShown: app.takt.logic.NowCard? = null
    private val liveSignal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    @Suppress("unused")
    private val liveLoop = scope.launch { for (x in liveSignal) showLive() }
    /** A meeting is being recorded (declared before init: the Live Activity reads it from the start). */
    var recording by mutableStateOf(false)
    var recPaused by mutableStateOf(false)
    private var syncTicks = 0
    private val syncLock = kotlinx.coroutines.sync.Mutex()
    private val cloudSync = services.cloud?.let { app.takt.logic.CloudSync(repo, it, newId = ::newId) }

    // ---------- Takt Cloud: the account on the Takt server ----------
    /** Null only where the platform has no secure place for the session (then sync is not offered). */
    val server: app.takt.logic.server.ServerSession? = services.secrets?.let { app.takt.logic.server.ServerSession(services.httpCall, it, { clock.now().epochSeconds }) }
    private val serverDrive = server?.let { app.takt.logic.server.ServerDrive(it, scope) }
    private val serverSync = serverDrive?.let { app.takt.logic.CloudSync(repo, it, app.takt.data.CalendarRepository.SERVER_BASE_BLOB, ::newId) }
    var serverOn by mutableStateOf(server?.signedIn == true)
        private set
    var serverConfig by mutableStateOf<app.takt.logic.server.ServerConfig?>(null)
        private set
    var serverState by mutableStateOf<app.takt.logic.CloudSync.Outcome?>(null)
        private set
    var serverAt by mutableStateOf<kotlin.time.Instant?>(null)
        private set
    var serverSyncing by mutableStateOf(false)
        private set
    /** The calendar as it was after the last round with the server: anything else is still waiting to be sent. */
    private var serverSynced: app.takt.domain.model.CalendarData? = null
    var serverBusy by mutableStateOf(false)
        private set
    var serverError by mutableStateOf<String?>(null)
    var serverDevices by mutableStateOf<List<app.takt.logic.server.ServerDevice>>(emptyList())
        private set
    var pairCode by mutableStateOf<String?>(null)
        private set
    val serverModel: app.takt.logic.server.ServerModel? = server?.let { s ->
        app.takt.logic.server.ServerModel(s, services.http, { serverConfig }, { cal.settings.serverAi })
    }
    /** How the last iCloud round went, for the profile; null before the first one. */
    var cloudState by mutableStateOf<app.takt.logic.CloudSync.Outcome?>(null)
        private set
    var cloudAt by mutableStateOf<kotlin.time.Instant?>(null)
        private set

    init {
        // Siri, Shortcuts or a takt://add link: straight to the review of that phrase.
        services.inbox?.listen { text -> receivePhrase(text) }
        services.inbox?.listenFiles { name, bytes -> if (isAudioName(name)) receiveAudio(name, bytes) else receiveIcs(bytes) }
        // «Последняя встреча» on the Home Screen follows the meetings (and the language).
        services.liveActivity?.let { live ->
            scope.launch {
                repo.data.map { d -> app.takt.domain.text.Lang.current to lastMeetingGlance(d) }.distinctUntilChanged().collectLatest { (_, g) ->
                    kotlinx.coroutines.delay(400)
                    runCatching { live.lastMeeting(g) }
                }
            }
        }
        // A tapped notification: the event, the day or the journal page it was about.
        services.inbox?.listenOpen { target -> openTarget(target) }
        services.reminders?.let { r ->
            scope.launch {
                repo.data.map { Triple(it.events, it.settings, it.pages.filter { p -> !p.isEmpty }.map { p -> p.date }) }.distinctUntilChanged().collectLatest {
                    kotlinx.coroutines.delay(600)
                    syncReminders()
                }
            }
        }
        // The interface language follows the setting (or the system, for «auto») at once.
        scope.launch {
            repo.data.map { it.settings.language to it.settings.speechLanguage }.distinctUntilChanged().collect { (ui, speech) ->
                app.takt.domain.text.Lang.current = app.takt.domain.text.Lang.resolve(ui, services.systemLanguage)
                app.takt.domain.text.Lang.speech = speech.takeIf { it in setOf("ru", "uk", "en") }
            }
        }
        // «Такт Плюс»: what is owned now, and what arrives later (renewals, Ask to Buy, other devices).
        services.store?.let { store ->
            store.listen { plusOwned = it }
            scope.launch { plusOwned = runCatching { store.owned() }.getOrDefault(emptySet()) }
        }
        // The Live Activity follows the events (done, moved, deleted) at once.
        if (services.liveActivity != null) scope.launch {
            repo.data.map { it.events to it.settings.liveActivity }.distinctUntilChanged().collect { refreshLive() }
        }
        // Two-way sync: shortly after Takt's events change.
        if (services.systemCalendar?.sync != null) scope.launch {
            repo.data.map { it.events to it.settings.syncSystemCalendar }.distinctUntilChanged().collectLatest { (_, on) ->
                if (!on) return@collectLatest
                kotlinx.coroutines.delay(1500)
                syncCalendar()
            }
        }
        // iCloud: a few seconds after any change here, and whenever another device wrote.
        if (cloudSync != null) {
            services.cloud?.listenChanges { scope.launch { syncCloud() } }
            scope.launch {
                repo.data.map { app.takt.logic.CloudMerge.shared(it) to it.settings.icloud }.distinctUntilChanged().collectLatest { (_, on) ->
                    if (!on || repo.state.value != app.takt.data.LoadState.Ready) return@collectLatest
                    kotlinx.coroutines.delay(2500)
                    syncCloud()
                }
            }
        }
        services.lock?.onLeave { if (cal.settings.lockApp && services.lock.available()) { locked = true; stopListening() } }
        startServerSync()
    }

    /** The Takt server: a round shortly after any change here, at once when another device wrote, and again and
     *  again while the network is gone (the changes wait on the device, nothing is lost). */
    private fun startServerSync() {
        val s = server ?: return
        val drive = serverDrive ?: return
        s.onChange {
            val was = serverOn
            serverOn = s.signedIn
            if (!s.signedIn) {
                drive.reset(); serverState = null; serverAt = null; serverSynced = null; serverDevices = emptyList(); pairCode = null
                if (was) scope.launch { runCatching { repo.blobs.delete(app.takt.data.CalendarRepository.SERVER_BASE_BLOB) } }
            }
        }
        drive.listenChanges { scope.launch { syncServer() } }
        scope.launch { refreshServerConfig() }
        scope.launch {
            repo.data.map { app.takt.logic.CloudMerge.shared(it) }.distinctUntilChanged().collectLatest {
                if (!s.signedIn || repo.state.value != app.takt.data.LoadState.Ready) return@collectLatest
                kotlinx.coroutines.delay(2500)
                syncServer()
            }
        }
        scope.launch {
            var pause = 15_000L
            while (true) {
                kotlinx.coroutines.delay(pause)
                if (!s.signedIn) { pause = 30_000; continue }
                val failed = serverState !is app.takt.logic.CloudSync.Outcome.Done
                if (failed || serverPending()) {
                    syncServer()
                    pause = if (serverState is app.takt.logic.CloudSync.Outcome.Done) 15_000 else (pause * 2).coerceAtMost(300_000)
                } else pause = 60_000
            }
        }
    }

    /** One round with the Takt server. Quiet: the profile shows how it went. */
    suspend fun syncServer() {
        val sync = serverSync ?: return
        if (server?.signedIn != true || repo.state.value != app.takt.data.LoadState.Ready) return
        serverSyncing = true
        try {
            val outcome = sync.run()
            serverState = outcome
            if (outcome is app.takt.logic.CloudSync.Outcome.Done) {
                serverAt = clock.now()
                serverSynced = app.takt.logic.CloudMerge.shared(repo.data.value)
            }
        } finally {
            serverSyncing = false
        }
    }

    /** Something changed here since the last round with the server (waiting for the network). */
    fun serverPending(): Boolean = serverOn && serverSynced?.let { it != app.takt.logic.CloudMerge.shared(cal) } ?: true

    suspend fun refreshServerConfig() {
        serverConfig = runCatching { server?.config() }.getOrNull() ?: serverConfig
    }

    /** One line for the profile row. */
    fun serverSummary(): String = when {
        !serverOn -> tr("Выключена: всё только на этом устройстве")
        serverSyncing && serverAt == null -> tr("Синхронизирую…")
        serverState is app.takt.logic.CloudSync.Outcome.Failed || serverState is app.takt.logic.CloudSync.Outcome.Unavailable ->
            if (serverPending()) tr("Нет связи — изменения сохранены здесь и уйдут сами") else tr("Нет связи с сервером — попробую позже")
        serverPending() && serverAt != null -> tr("Отправляю изменения…")
        else -> serverAt?.let { tr("Обновлено в {0}", Ru.time(it.toLocalDateTime(clock.timeZone()).let { t -> t.hour * 60 + t.minute })) } ?: tr("Включена")
    }

    private fun serverAction(block: suspend () -> Unit): kotlinx.coroutines.Job? {
        if (serverBusy) return null
        serverBusy = true
        serverError = null
        return scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                serverError = (e as? app.takt.logic.server.ServerError)?.message ?: tr("Не получилось. Попробуй ещё раз.")
            } finally {
                serverBusy = false
            }
        }
    }

    /** «Включить»: a new account with this device; the calendar already here is sent as it is (nothing deleted). */
    fun enableServer() = serverAction {
        server!!.createAccount(services.deviceName, services.platformId)
        afterSignIn()
    }

    /** Joins the account of another device by its code; both calendars are joined, nothing deleted. */
    fun joinServer(code: String) = serverAction {
        server!!.join(code, services.deviceName, services.platformId)
        afterSignIn()
    }

    fun loginServer(email: String, password: String) = serverAction {
        server!!.login(email, password, services.deviceName, services.platformId)
        afterSignIn()
    }

    fun setServerLogin(email: String, password: String) = serverAction {
        server!!.setLogin(email, password)
        toast.show(tr("Теперь войти можно и по почте."))
    }

    private suspend fun afterSignIn() {
        // A first round with no common past: both sides are joined and nothing is deleted.
        runCatching { repo.blobs.delete(app.takt.data.CalendarRepository.SERVER_BASE_BLOB) }
        serverDrive?.reset()
        serverOn = true
        refreshServerConfig()
        syncServer()
        loadServerDevices()
    }

    fun showPairCode() = serverAction {
        val code = server!!.pairCode()
        pairCode = code
        // The server forgets it after 10 minutes: never leave a dead code on screen.
        scope.launch { kotlinx.coroutines.delay(10 * 60_000L); if (pairCode == code) pairCode = null }
    }

    /** Attachments over the server's limit stay on this device only. */
    fun serverLocalOnly(): Int = serverDrive?.localOnly?.size ?: 0

    /** The account has no other way back in after this device signs out: no e-mail and no other device. */
    fun serverLastWayIn(): Boolean = server?.email == null && serverDevices.size <= 1

    fun loadServerDevices() = scope.launch {
        serverDevices = runCatching { server?.devices() }.getOrNull() ?: serverDevices
    }

    fun removeServerDevice(id: String) = serverAction {
        server!!.removeDevice(id)
        serverDevices = serverDevices.filter { it.id != id }
    }

    /** Signs this device out; its calendar stays here. Sends what is waiting first, if the network is there. */
    fun signOutServer() = serverAction {
        if (serverPending()) runCatching { syncServer() }
        server!!.signOut()
        toast.show(tr("Синхронизация выключена. Календарь остался на устройстве."))
    }

    /** Deletes the account and all its data on the server; every device keeps its own calendar. */
    fun deleteServerAccount() = serverAction {
        server!!.deleteAccount()
        toast.show(tr("Аккаунт и данные на сервере удалены. Календарь остался на устройстве."))
    }

    fun setServerAi(on: Boolean) {
        scope.launch {
            repo.update { it.copy(settings = it.settings.copy(serverAi = on)) }
            if (on) refreshServerConfig()
        }
    }

    /** One round with iCloud; quiet: the profile shows how it went. */
    suspend fun syncCloud() {
        val sync = cloudSync ?: return
        // With the Takt server on, the calendar goes there; two clouds at once could pass deletions in circles.
        if (serverOn) return
        if (!cal.settings.icloud || repo.state.value != app.takt.data.LoadState.Ready) return
        val outcome = sync.run()
        cloudState = outcome
        if (outcome is app.takt.logic.CloudSync.Outcome.Done) cloudAt = clock.now()
    }

    fun setIcloud(on: Boolean) {
        scope.launch {
            repo.update { it.copy(settings = it.settings.copy(icloud = on)) }
            if (on) syncCloud() else cloudState = null
        }
    }

    /** One line about iCloud for the profile row. */
    fun cloudSummary(): String = when (val s = cloudState) {
        null -> if (cal.settings.icloud) services.cloud?.unavailableReason() ?: tr("Все устройства с твоим iCloud") else tr("Выключено")
        is app.takt.logic.CloudSync.Outcome.Unavailable -> s.reason
        app.takt.logic.CloudSync.Outcome.Failed -> tr("Не получилось — попробую позже")
        is app.takt.logic.CloudSync.Outcome.Done -> cloudAt?.let { tr("Обновлено в {0}", Ru.time(it.toLocalDateTime(clock.timeZone()).let { t -> t.hour * 60 + t.minute })) } ?: tr("Обновлено")
    }

    /** Right after the calendar loads: move the key to the Keychain, close the app if the lock is on. */
    fun afterLoad() {
        if (!draftTracking) { draftTracking = true; trackDrafts() }
        scope.launch {
            PlanDraft.decode(runCatching { repo.blobs.get(PlanDraft.BLOB) }.getOrNull())?.let { planDraft = it }
            draftLoaded = true
        }
        count { UsageLog.opened(it, today.toEpochDays().toInt(), clock.now().epochSeconds) }
        toast.undone = { count { it.copy(undos = it.undos + 1) } }
        pendingPhrase?.let { pendingPhrase = null; scope.launch { receivePhrase(it) } }
        pendingIcs?.let { pendingIcs = null; scope.launch { receiveIcs(it) } }
        pendingAudio?.let { pendingAudio = null; scope.launch { receiveAudio(it.first, it.second) } }
        pendingTarget?.let { pendingTarget = null; openTarget(it) }
        if (cloudSync != null) scope.launch { syncCloud() }
        services.secrets?.let { store ->
            val inFile = cal.settings.cloud.key
            secretKey = store.read(CLOUD_KEY) ?: ""
            if (inFile.isNotBlank()) {
                if (secretKey.isNullOrBlank()) { store.write(CLOUD_KEY, inFile); secretKey = inFile }
                scope.launch { repo.update { it.copy(settings = it.settings.copy(cloud = it.settings.cloud.copy(key = ""))) } }
            }
        }
        if (cal.settings.lockApp && services.lock?.available() == true) { locked = true; unlock() }
        fillSeries()
    }

    /** Re-plans the notifications for the coming week (called after any change, debounced). */
    suspend fun syncReminders() {
        val r = services.reminders ?: return
        if (!r.allowed()) return
        r.replace(app.takt.logic.ReminderPlan.build(cal.events, cal.settings, clock.now(), clock.timeZone(), cal.pages))
    }

    /** After the first added event, one calm question; never asked again. */
    private suspend fun offerReminders() {
        val r = services.reminders ?: return
        if (cal.settings.remindersAsked) return
        repo.update { it.copy(settings = it.settings.copy(remindersAsked = true)) }
        if (r.allowed()) return
        val yes = alert.confirm(tr("Напоминать о делах?"), tr("Такт тихо напомнит за {0} минут, когда пора начинать следующее дело, и утром покажет план.", cal.settings.remindBefore), tr("Напоминать"), tr("Не сейчас"))
        if (yes && r.allow()) syncReminders()
    }

    var remindersOn by mutableStateOf<Boolean?>(null)
        private set

    fun refreshRemindersState() {
        val r = services.reminders ?: return
        scope.launch { remindersOn = r.allowed() }
    }

    fun setRemindBefore(min: Int) {
        scope.launch {
            repo.update { it.copy(settings = it.settings.copy(remindBefore = min, remindersAsked = true)) }
            if (min > 0) ensureReminders()
        }
    }

    fun setMorningDigest(on: Boolean) {
        scope.launch {
            repo.update { it.copy(settings = it.settings.copy(morningDigest = on, remindersAsked = true)) }
            if (on) ensureReminders()
        }
    }

    fun setLanguage(lang: String) {
        // Applied at once (not after the save), so the first screen redraws under the finger.
        app.takt.domain.text.Lang.current = app.takt.domain.text.Lang.resolve(lang, services.systemLanguage)
        scope.launch { repo.update { it.copy(settings = it.settings.copy(language = lang)) } }
    }

    fun setTextScale(scale: Float) {
        scope.launch { repo.update { it.copy(settings = it.settings.copy(textScale = scale)) } }
    }

    fun setSpeechLanguage(lang: String) {
        app.takt.domain.text.Lang.speech = lang.takeIf { it in setOf("ru", "uk", "en") }
        scope.launch { repo.update { it.copy(settings = it.settings.copy(speechLanguage = lang)) } }
    }

    val plusOpen: Boolean get() = app.takt.logic.Plus.open(plusOwned)

    /** Opening the Plus screen: prices in the person's currency. */
    fun loadPlus() {
        val store = services.store ?: run { plusProducts = emptyList(); return }
        scope.launch {
            plusProducts = app.takt.logic.Plus.sorted(runCatching { store.products(app.takt.logic.Plus.ids) }.getOrDefault(emptyList())) { it.id }
            plusOwned = runCatching { store.owned() }.getOrDefault(plusOwned)
        }
    }

    fun buyPlus(id: String) {
        val store = services.store ?: return
        if (plusBusy) return
        plusBusy = true
        scope.launch {
            try {
                when (runCatching { store.buy(id) }.getOrDefault(app.takt.platform.BuyResult.Failed)) {
                    app.takt.platform.BuyResult.Bought -> {
                        plusOwned = runCatching { store.owned() }.getOrDefault(plusOwned + id)
                        sound(app.takt.platform.Sound.DayDone)
                        cheers++
                        toast.show(tr("Спасибо! Такт Плюс включён"))
                    }
                    app.takt.platform.BuyResult.Pending -> toast.show(tr("Покупка ждёт подтверждения"))
                    app.takt.platform.BuyResult.Cancelled -> {}
                    app.takt.platform.BuyResult.Failed -> toast.show(tr("Не получилось купить. Попробуй ещё раз."))
                }
            } finally {
                plusBusy = false
            }
        }
    }

    fun restorePlus() {
        val store = services.store ?: return
        if (plusBusy) return
        plusBusy = true
        scope.launch {
            try {
                plusOwned = runCatching { store.restore() }.getOrDefault(plusOwned)
                toast.show(if (app.takt.logic.Plus.owns(plusOwned)) tr("Покупки восстановлены") else tr("На этом Apple ID покупок Такта нет"))
            } finally {
                plusBusy = false
            }
        }
    }

    fun setLiveActivity(on: Boolean) {
        scope.launch {
            repo.update { it.copy(settings = it.settings.copy(liveActivity = on)) }
            refreshLive()
        }
    }


    /** Puts the event going on now on the Lock Screen, or takes it away; only talks to the system when it changed. */
    /**
     * Asks for the Lock Screen card to be brought up to date. It is called from more than one thread (a recording
     * starting while the calendar saves), so one loop builds and shows the cards in turn, from the newest state:
     * a stale card can never land after the recording one.
     */
    fun refreshLive() {
        if (services.liveActivity == null) return
        liveSignal.trySend(Unit)
    }

    private fun showLive() {
        val live = services.liveActivity ?: return
        val card = if (recording && live.available()) recordingCard()
        else if (cal.settings.liveActivity && live.available()) {
            val now = clock.now().toLocalDateTime(clock.timeZone())
            app.takt.logic.NowCard.pick(cal.events, now.date, now.hour * 60 + now.minute, clock.timeZone())
        } else null
        if (card == liveShown) return
        liveShown = card
        runCatching { live.show(card) }
    }

    /** The second (since 1970) the recording would have started at without pauses; moves on resume. */
    private var recFrom = 0L

    /** While recording, the Lock Screen and the Dynamic Island show the meeting and its running time, whatever the setting. */
    private fun recordingCard(): app.takt.logic.NowCard {
        val mt = meeting()
        val title = cal.events.firstOrNull { it.id == mt?.eventId }?.title?.ifBlank { null } ?: tr("Встреча")
        val now = clock.now().epochSeconds
        return app.takt.logic.NowCard(
            mt?.eventId ?: "", title, "waveform", recFrom, if (recPaused) maxOf(recFrom + 1, now) else recFrom + 12 * 3600,
            0xFF6B5E, if (recPaused) tr("Пауза") else tr("Идёт запись"), recording = true,
        )
    }

    fun setEveningDigest(on: Boolean) {
        scope.launch {
            repo.update { it.copy(settings = it.settings.copy(eveningDigest = on, remindersAsked = true)) }
            if (on) ensureReminders()
        }
    }

    private var pendingTarget: String? = null

    /** Opens what a notification or the widget was about: «event:<id>», «day:<date>», «page:<date>», «voice» or «meeting:new|current». */
    fun openTarget(target: String) {
        if (repo.state.value != app.takt.data.LoadState.Ready) { pendingTarget = target; return }
        val kind = target.substringBefore(':')
        val value = target.substringAfter(':', "")
        // «day:today» comes from the Live Activity, which knows no dates of its own.
        val date = if (value == "today") today else runCatching { LocalDate.parse(value) }.getOrNull()
        quick = null
        when (kind) {
            "event" -> {
                val e = byId(value) ?: return
                day = e.date
                nav.reset(Route.Day)
                nav.push(Route.Detail(e.id), "tile-${e.id}")
            }
            "day" -> if (date != null) { day = date; nav.reset(Route.Day) }
            "page" -> if (date != null) { day = date; nav.reset(Route.Day); openPage(date, "page") }
            // The «Сказать дело» widget: today, then the voice screen, which starts listening by itself.
            "voice" -> { day = today; nav.reset(Route.Day); quickVoice() }
            // The «Запись встречи» control and widget start a new recording; the Live Activity of one opens it.
            "meeting" -> when {
                recording || value == "current" -> if (meetingId != null && nav.current != Route.Meeting) nav.push(Route.Meeting, "live")
                value == "new" && services.meeting != null -> { day = today; nav.reset(Route.Day); openMeeting(null, "widget") }
                // «Последняя встреча» on the Home Screen: that meeting.
                meetingFor(value) != null -> { byId(value)?.let { day = it.date }; nav.reset(Route.Day); openMeeting(value, "widget") }
            }
        }
    }

    private suspend fun ensureReminders() {
        val r = services.reminders ?: return
        val ok = r.allowed() || r.allow()
        remindersOn = ok
        if (!ok) toast.show(tr("Уведомления выключены в настройках iPhone: Настройки › Такт › Уведомления."))
        else syncReminders()
    }

    fun alertsSummary(s: app.takt.domain.model.UserSettings): String = listOfNotNull(
        if (services.sound != null) (if (s.sounds) tr("Звуки") else tr("Без звуков")) else null,
        if (services.reminders != null) (if (s.remindBefore > 0) tr("за {0} мин", s.remindBefore) else tr("без напоминаний")) else null,
    ).joinToString(" · ")

    // ---------- people ----------

    fun addPerson(name: String): app.takt.domain.model.Person? {
        val n = name.trim().take(40)
        if (n.isEmpty()) return null
        cal.people.firstOrNull { it.name.equals(n, ignoreCase = true) }?.let { return it }
        val p = app.takt.domain.model.Person(newId(), n, app.takt.logic.People.colorFor(cal.people.size))
        scope.launch { repo.update { it.copy(people = it.people + p) } }
        return p
    }

    fun removePerson(id: String) {
        scope.launch {
            val snap = repo.update { d -> d.copy(people = d.people.filter { it.id != id }, events = d.events.map { e -> if (id in e.people) e.copy(people = e.people - id) else e }) }
            toast.show(tr("Убрано из людей")) { scope.launch { repo.restore(snap) } }
        }
    }

    fun recolorPerson(id: String, color: EventColor) {
        scope.launch { repo.update { d -> d.copy(people = d.people.map { if (it.id == id) it.copy(color = color) else it }) } }
    }

    fun toggleDraftPerson(id: String) = updateDraftEvent { e -> e.copy(people = if (id in e.people) e.people - id else e.people + id) }

    /** A new friend typed right in the editor: saved and put on the event. */
    fun addDraftPerson(name: String) {
        val p = addPerson(name) ?: return
        updateDraftEvent { e -> if (p.id in e.people) e else e.copy(people = e.people + p.id) }
    }

    /** People on an event, in the order of the list. */
    fun peopleOf(e: TaktEvent, all: List<app.takt.domain.model.Person> = cal.people) = e.people.mapNotNull { id -> all.firstOrNull { it.id == id } }

    /** Events shared with a person, the nearest first. */
    fun eventsWith(id: String): List<TaktEvent> = cal.events.filter { id in it.people && it.date >= today }.sortedWith(compareBy({ it.date }, { it.startMinute ?: 1500 }))

    /** An .ics a friend sent (opened in Takt): straight to the review, with the sender and participants as people. */
    fun receiveIcs(bytes: ByteArray) {
        if (repo.state.value != app.takt.data.LoadState.Ready) { pendingIcs = bytes; return }
        if (bytes.size > Ics.MAX_BYTES) { toast.show(tr("Файл слишком большой.")); return }
        val r = Ics.decode(bytes.decodeToString(), cal.events, zone, cal.settings.defaultDurationMin, ::newId, requireCalendar = true)
        if (r == null || r.events.isEmpty()) {
            toast.show(if (r != null && r.duplicates > 0) tr("Это событие уже есть в календаре.") else tr("В файле нет событий, которые можно добавить."))
            return
        }
        val me = cal.settings.name.trim().lowercase()
        val fresh = mutableListOf<app.takt.domain.model.Person>()
        fun personFor(name: String): app.takt.domain.model.Person? {
            if (name.trim().lowercase() == me && me.isNotEmpty()) return null
            return (cal.people + fresh).firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
                ?: app.takt.domain.model.Person(newId(), name.trim(), app.takt.logic.People.colorFor(cal.people.size + fresh.size)).also { fresh += it }
        }
        review = ReviewState(
            items = r.events.map { e0 ->
                val e = e0.copy(people = (r.people[e0.id] ?: emptyList()).mapNotNull { personFor(it)?.id }.distinct())
                ReviewItem(e, true, e.title, Ru.numeric(e.date), e.startMinute?.let(Ru::time) ?: "", e.durationMin.toString())
            },
            newPeople = fresh,
            from = r.from,
        )
        reviewError = null
        reviewSource = null
        quick = null
        nav.reset(Route.Day)
        nav.push(Route.Review, "invite")
    }

    private var pendingIcs: ByteArray? = null
    private var pendingAudio: Pair<String, ByteArray>? = null

    private fun isAudioName(name: String): Boolean = app.takt.platform.mimeFromName(name).startsWith("audio/") ||
        name.substringAfterLast('.').lowercase() in setOf("m4a", "mp3", "wav", "aac", "caf", "aiff", "aif", "ogg", "oga", "opus", "amr", "3gp", "flac", "webm")

    // ---------- connections: invitations, phone calendars, phrases from outside ----------

    /** Sends the event to someone: a message with Google/Outlook links and an .ics for Apple and others. */
    fun invite(id: String, copy: (String) -> Unit) {
        val e = byId(id) ?: return
        val names = e.people.mapNotNull { id -> cal.people.firstOrNull { it.id == id }?.name }
        val msg = app.takt.logic.Invite.build(e, clock.now(), cal.settings.name, names)
        scope.launch {
            val bytes = msg.ics.encodeToByteArray()
            if (services.files.sharesText) {
                runCatching { services.files.share(msg.text, msg.fileName, "text/calendar", bytes) }
            } else {
                copy(msg.text)
                toast.show(tr("Приглашение скопировано — вставь его в чат"))
                runCatching { services.files.save(msg.fileName, "text/calendar", bytes) }
            }
        }
    }

    /** The «Мой день» picture: the share sheet on iPhone (stories, messages, Photos), a file elsewhere. */
    fun shareStory(d: LocalDate, png: ByteArray) {
        if (png.isEmpty()) { toast.show(tr("Не получилось нарисовать картинку")); return }
        scope.launch {
            val ok = runCatching { services.files.save("takt-${d}.png", "image/png", png) }.getOrDefault(false)
            if (ok) sound(app.takt.platform.Sound.Done)
        }
    }

    /** A phrase that arrived while the calendar was still loading. */
    private var pendingPhrase: String? = null

    fun receivePhrase(text: String) {
        val t = text.trim().take(500)
        if (t.isEmpty()) return
        if (repo.state.value != app.takt.data.LoadState.Ready) { pendingPhrase = t; return }
        if (!cal.settings.started) scope.launch { repo.update { it.copy(settings = it.settings.copy(started = true)) } }
        quick = null
        phrase = t
        voiceError = null
        nav.reset(Route.Day)
        nav.push(Route.Voice, "add")
        scope.launch { parsePhrase() }
    }

    /** Grows when the phone calendar may have changed (access given, app reopened), so the day re-reads it. */
    var foreignTick by mutableStateOf(0)
        private set

    fun foreignOn(d: LocalDate, s: app.takt.domain.model.UserSettings = cal.settings, own: List<TaktEvent> = cal.events): List<app.takt.platform.ForeignEvent> {
        val sys = services.systemCalendar ?: return emptyList()
        if (!s.showSystemCalendar || !sys.allowed()) return emptyList()
        val mine = own.filter { it.date == d }.map { it.title.trim().lowercase() to it.startMinute }.toSet()
        // An event Takt itself sent to the phone calendar is not shown twice.
        return runCatching { sys.events(d, zone) }.getOrDefault(emptyList())
            .filter { (it.title.trim().lowercase() to it.startMinute) !in mine }
    }

    /**
     * Events of the phone's other calendars (work, family) as busy time for planning: Takt places its tasks
     * around them and never changes them. Only when the person turned «Показывать календарь телефона» on.
     */
    fun foreignBusy(d: LocalDate): List<TaktEvent> = foreignOn(d).mapNotNull { f ->
        f.startMinute?.let { TaktEvent("foreign:" + f.calendar + ":" + it, f.title, d, it, f.durationMin.coerceAtLeast(5), zone, fixed = true) }
    }

    fun setShowSystemCalendar(on: Boolean) {
        val sys = services.systemCalendar ?: return
        scope.launch {
            if (on && !sys.allowed() && !sys.allow()) {
                toast.show(tr("Нет доступа к календарю: Настройки iPhone › Такт › Календари."))
                return@launch
            }
            repo.update { it.copy(settings = it.settings.copy(showSystemCalendar = on)) }
            foreignTick++
        }
    }

    fun refreshForeign() { foreignTick++ }

    /** Back in the app or a minute passed: the phone calendar may have changed. */
    fun onTick(foreground: Boolean = false) {
        foreignTick++
        refreshLive()
        fillSeries()
        if (foreground || ++syncTicks % 5 == 0) scope.launch { syncCalendar() }
    }


    /** The two-way sync with the «Такт» calendar on the phone (see CalSync); quiet unless the phone changed Takt. */
    suspend fun syncCalendar(announce: Boolean = false) {
        val sys = services.systemCalendar ?: return
        val sync = sys.sync ?: return
        if (!cal.settings.syncSystemCalendar || !sys.allowed()) return
        if (!syncLock.tryLock()) return
        try {
            // EventKit reads and writes can take a while with many events: off the main thread, so the UI never stutters.
            val calendarId = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { sync.prepare() }.getOrNull() }
            if (calendarId == null) {
                if (announce) toast.show(tr("Не получилось создать календарь «Такт» на iPhone."))
                return
            }
            val snapshot = cal
            val day0 = today
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching { app.takt.logic.CalSync.run(snapshot, sync, calendarId, day0, zone, ::newId) }.getOrNull()
            } ?: return
            repo.update { result.applyTo(it) }
            if (result.changesTakt) foreignTick++
            if (announce) toast.show(tr("Календарь «Такт» готов на iPhone"))
            else if (result.pulled > 0 || result.deletes.isNotEmpty()) toast.show(tr("Обновлено из Календаря iPhone: {0}", result.pulled + result.deletes.size))
        } finally {
            syncLock.unlock()
        }
    }

    fun setSyncSystemCalendar(on: Boolean) {
        val sys = services.systemCalendar ?: return
        scope.launch {
            if (on && !sys.allowed() && !sys.allow()) {
                toast.show(tr("Нет доступа к календарю: Настройки iPhone › Такт › Календари."))
                return@launch
            }
            repo.update { it.copy(settings = it.settings.copy(syncSystemCalendar = on)) }
            if (on) syncCalendar(announce = true)
        }
    }

    fun addToSystemCalendar(id: String) {
        val sys = services.systemCalendar ?: return
        val e = byId(id) ?: return
        scope.launch {
            if (!sys.allowed() && !sys.allow()) { toast.show(tr("Нет доступа к календарю: Настройки iPhone › Такт › Календари.")); return@launch }
            try {
                val name = sys.add(e)
                sound(app.takt.platform.Sound.Added)
                toast.show(tr("Добавлено в календарь «{0}»", name))
                foreignTick++
            } catch (t: Throwable) {
                toast.show(t.message ?: tr("Не получилось добавить в календарь."))
            }
        }
    }

    fun unlock() {
        val lock = services.lock ?: run { locked = false; return }
        if (unlocking) return
        unlocking = true
        lock.unlock(tr("Открыть календарь")) { ok ->
            unlocking = false
            if (ok) locked = false
        }
    }

    fun lockLabel(): String? = services.lock?.takeIf { it.available() }?.label()

    /** Turning the lock on asks for Face ID once, so a person cannot lock themselves out by mistake. */
    fun setLockApp(on: Boolean) {
        val lock = services.lock ?: return
        if (!on) { scope.launch { repo.update { it.copy(settings = it.settings.copy(lockApp = false)) } }; return }
        if (!lock.available()) { toast.show(tr("Сначала включи код-пароль в настройках телефона")); return }
        lock.unlock(tr("Включить вход по {0}", lock.label())) { ok ->
            if (ok) scope.launch { repo.update { it.copy(settings = it.settings.copy(lockApp = true)) } }
        }
    }
    val zone: String get() = clock.timeZone().id

    var today by mutableStateOf(clock.today())
        private set
    var day by mutableStateOf(clock.today())
    var month by mutableStateOf(Days.monthStart(clock.today()))

    /** Called on every screen change and once a minute: after midnight «today» moves, and so does the day if it showed today. */
    fun refreshToday() {
        val t = clock.today()
        if (t == today) return
        if (day == today) day = t
        today = t
    }

    fun eventsOn(d: LocalDate, all: List<TaktEvent> = cal.events): List<TaktEvent> =
        all.filter { it.date == d }.sortedWith(compareBy({ it.startMinute ?: 1500 }, { it.title }))

    fun byId(id: String): TaktEvent? = cal.events.firstOrNull { it.id == id }

    private fun blank(start: Int? = 720, symbol: EventSymbol = EventSymbol.Book) = TaktEvent(
        id = newId(), title = "", date = day, startMinute = start, durationMin = cal.settings.defaultDurationMin,
        timeZone = zone, symbol = symbol,
    )

    // ---------- start, days, tabs ----------

    /** A tool chosen in the «Добавить» sheet replaces the sheet; from a menu or shortcut it opens on top. */
    private fun fromAdd(route: Route) = if (nav.current == Route.Add || nav.current == Route.Voice) { stopListening(); nav.replace(route) } else nav.push(route)

    /**
     * First run, step 1 → 2: the voice screen opens over the start screen. The microphone is asked for only
     * when the person taps it ([typed] opens the text field first). The app counts as started once the first
     * plan is saved ([finishOnboarding]); closing the voice screen returns to the start.
     */
    var onboarding by mutableStateOf(false)
        private set
    /** The voice screen opened for typing: no automatic listening. */
    var typeFirst by mutableStateOf(false)
        private set

    fun start(typed: Boolean = false) {
        onboarding = true
        phrase = ""
        voiceError = null
        typeFirst = typed || services.speech.availability() is Availability.Unavailable
        nav.push(Route.Voice, "start")
    }

    /** «Пропустить»: straight to the (empty) day. */
    fun skipStart() {
        count { if (it.onboarding.isEmpty()) it.copy(onboarding = "skipped") else it }
        finishOnboarding()
        nav.reset(Route.Day)
    }

    private fun finishOnboarding() {
        onboarding = false
        if (!cal.settings.started) scope.launch { repo.update { it.copy(settings = it.settings.copy(started = true)) } }
    }

    /**
     * «Встречи — тоже в календарь» on the day: an extra, shown once the person has planned something
     * and until a meeting is recorded or the card is closed.
     */
    val showMeetingIntro: Boolean
        get() = services.meeting != null && !cal.settings.meetingIntroDone && cal.events.size >= 2 &&
            cal.meetings.none { it.pieces.isNotEmpty() && it.id != EXAMPLE_MEETING }

    // ---------- inbox: tasks without a time ----------

    /**
     * «Входящие»: undone tasks without a time, from two weeks back on; no meetings, no series. The past ones
     * get today when they are given a time.
     */
    fun inbox(d: CalendarData = cal): List<TaktEvent> {
        val from = Days.shift(today, -14)
        val meetings = d.meetings.map { it.eventId }.toSet()
        return d.events.filter { it.startMinute == null && !it.done && it.date >= from && it.seriesId.isEmpty() && it.id !in meetings }
            .sortedWith(compareBy({ it.date }, { it.title }))
    }

    /** «Найти время»: [ids] go into free windows of their day (the past ones of today). What does not fit stays. */
    fun findTime(ids: List<String>) {
        val tasks = cal.events.filter { it.id in ids && it.startMinute == null }.map { if (it.date < today) it.copy(date = today) else it }
        if (tasks.isEmpty()) return
        scope.launch {
            val defaults = PlanState()
            val from = Ru.parseTime(defaults.from) ?: 540
            val to = Ru.parseTime(defaults.to) ?: 1260
            val gap = defaults.gap.toIntOrNull() ?: 10
            val placed = mutableMapOf<String, Pair<LocalDate, Int>>()
            for ((date, list) in tasks.groupBy { it.date }) {
                val fixed = cal.events.filter { it.date == date && it.startMinute != null }
                val r = services.planner.propose(PlanRequest(date, fixed, list, from, to, gap, false, nowMinute = if (date == today) clock.minuteOfDay() else null, spread = true))
                r.placed.forEach { placed[it.eventId] = date to it.startMinute }
            }
            if (placed.isEmpty()) { toast.show(tr("Свободных окон нет. Дело подождёт во входящих.")); return@launch }
            val snap = repo.update { c -> c.copy(events = c.events.map { e -> placed[e.id]?.let { (d, m) -> e.copy(date = d, startMinute = m) } ?: e }) }
            sound(app.takt.platform.Sound.Added)
            val one = placed.entries.singleOrNull()
            toast.show(
                when {
                    one != null -> tr("Поставил: {0}, {1}", dayWord(one.value.first), Ru.time(one.value.second))
                    placed.size == tasks.size -> tr("Расставил по времени: {0}", Ru.plural(placed.size, Ru.TASKS))
                    else -> tr("Расставил по времени: {0}, без времени осталось {1}", Ru.plural(placed.size, Ru.TASKS), tasks.size - placed.size)
                },
            ) { scope.launch { repo.restore(snap) } }
        }
    }

    /** «сегодня», «завтра» or «пятница, 25 декабря». */
    fun dayWord(d: LocalDate): String = when (d) {
        today -> tr("сегодня")
        Days.shift(today, 1) -> tr("завтра")
        else -> Ru.weekdayOf(d.dayOfWeek) + ", " + Ru.dayMonth(d)
    }

    /** «Не успел раньше»: undone plans of the last days, offered on today (see [app.takt.logic.Leftovers]). */
    val leftovers: List<TaktEvent>
        get() = if (cal.settings.leftoversHiddenOn == today.toString()) emptyList() else app.takt.logic.Leftovers.find(cal, today)

    /** Moves them all to today: times stay where they are still free, the rest get a free window; only a full day leaves some without a time. */
    fun carryLeftovers() {
        val list = leftovers
        if (list.isEmpty()) return
        val now = clock.minuteOfDay()
        scope.launch {
            var events = cal.events
            for (e in list) {
                val moved = app.takt.logic.Leftovers.carry(e, today, now, events)
                events = events.map { if (it.id == e.id) moved else it }
            }
            val ids = list.map { it.id }.toSet()
            val loose = events.filter { it.id in ids && it.startMinute == null }
            val placed = if (loose.isEmpty()) emptyMap() else {
                val defaults = PlanState()
                val fixed = events.filter { it.date == today && it.startMinute != null }
                services.planner.propose(
                    PlanRequest(today, fixed, loose, Ru.parseTime(defaults.from) ?: 540, Ru.parseTime(defaults.to) ?: 1260, defaults.gap.toIntOrNull() ?: 10, false, nowMinute = now, spread = true),
                ).placed.associate { it.eventId to it.startMinute }
            }
            val ready = events.map { e -> placed[e.id]?.let { e.copy(startMinute = it) } ?: e }.filter { it.id in ids }.associateBy { it.id }
            val snap = repo.update { d -> d.copy(events = d.events.map { ready[it.id] ?: it }) }
            sound(app.takt.platform.Sound.Added)
            val untimed = loose.size - placed.size
            val text = if (untimed > 0) tr("Перенёс на сегодня: {0}. Без свободного окна: {1} — они во входящих.", Ru.plural(list.size, Ru.TASKS), untimed)
            else tr("Перенёс на сегодня: {0}", Ru.plural(list.size, Ru.TASKS))
            toast.show(text) { scope.launch { repo.restore(snap) } }
        }
    }

    /** «Всё сделано»: they were done, just not marked. */
    fun leftoversDone() {
        val ids = leftovers.map { it.id }.toSet()
        if (ids.isEmpty()) return
        scope.launch {
            val snap = repo.update { d -> d.copy(events = d.events.map { if (it.id in ids) it.copy(done = true) else it }) }
            sound(app.takt.platform.Sound.Done)
            toast.show(tr("Отметил сделанными: {0}", Ru.plural(ids.size, Ru.TASKS))) { scope.launch { repo.restore(snap) } }
        }
    }

    /** «Не сейчас»: the card hides until tomorrow. */
    fun hideLeftovers() {
        scope.launch { repo.update { it.copy(settings = it.settings.copy(leftoversHiddenOn = today.toString())) } }
    }

    fun closeMeetingIntro() { scope.launch { repo.update { it.copy(settings = it.settings.copy(meetingIntroDone = true)) } } }

    /** «Посмотреть пример»: a ready meeting (yesterday at 10:00) with takeaways and tasks; it can be deleted like any other. */
    fun openExampleMeeting() {
        scope.launch {
            val existing = cal.meetings.firstOrNull { it.id == EXAMPLE_MEETING }
            if (existing != null) { openMeeting(existing.eventId, "intro"); return@launch }
            val e = TaktEvent(newId(), tr("Пример: планёрка"), Days.shift(today, -1), 600, 30, zone, symbol = EventSymbol.Screen, color = EventColor.Sky)
            val pieces = Meetings.example()
            val mt = app.takt.domain.model.Meeting(EXAMPLE_MEETING, e.id, seconds = 430, pieces = pieces, marks = listOf(50))
            repo.update { it.copy(events = it.events + e, meetings = it.meetings + mt.copy(summary = Meetings.rules(mt))) }
            openMeeting(e.id, "intro")
        }
    }

    fun pickDay(d: LocalDate) {
        day = d
        if (nav.current != Route.Day) nav.reset(Route.Day)
    }

    /** The text of the search screen; kept while the app runs, so going back to the results is cheap. */
    var searchQuery by mutableStateOf("")

    /** The calendar screen shows a month (false) or a week (true); the choice lasts while the app runs. */
    var weekMode by mutableStateOf(false)
    /** The week as a time grid (columns of days) or as a list; null — by screen width. */
    var weekGrid by mutableStateOf<Boolean?>(null)
    var week by mutableStateOf(Days.weekStart(clock.today()))

    fun openMonth(from: String) {
        month = Days.monthStart(day)
        week = Days.weekStart(day)
        nav.push(Route.Month, from)
    }

    private var lastSound = kotlin.time.TimeSource.Monotonic.markNow()

    /** Soft sound for a result, if sounds are on; never two within 250 ms. */
    fun sound(s: app.takt.platform.Sound) {
        val player = services.sound ?: return
        if (!cal.settings.sounds) return
        if (lastSound.elapsedNow().inWholeMilliseconds < 250) return
        lastSound = kotlin.time.TimeSource.Monotonic.markNow()
        runCatching { player.play(s.name, app.takt.platform.SoundSynth.wav(s)) }
    }

    fun setSounds(on: Boolean) {
        scope.launch { repo.update { it.copy(settings = it.settings.copy(sounds = on)) } }
        if (on) services.sound?.let { p -> runCatching { p.play("Done", app.takt.platform.SoundSynth.wav(app.takt.platform.Sound.Done)) } }
    }

    /** Grows each time the last open task of a day is ticked off; the day screen plays confetti. */
    var cheers by mutableStateOf(0)
        private set

    // ---------- now and focus ----------

    /** Seconds since midnight now, for the timers. */
    fun secondOfDay(): Int = clock.localNow().let { it.hour * 3600 + it.minute * 60 + it.second }

    fun openFocus(id: String, from: String) = nav.push(Route.Focus(id), from)

    /** «Готово» in the focus timer: the event is done, with the sound and the day's joy. */
    fun finishFocus(id: String) {
        val e = byId(id)
        if (e != null && !e.done) toggleDone(id)
        back()
    }

    /** «+10 минут»: the event goes on longer (the next ones do not move). */
    fun extendFocus(id: String, minutes: Int = 10) {
        scope.launch {
            repo.update { d -> d.copy(events = d.events.map { if (it.id == id) it.copy(durationMin = (it.durationMin + minutes).coerceAtMost(1440 - (it.startMinute ?: 0))) else it }) }
            sound(app.takt.platform.Sound.Added)
        }
    }

    fun toggleDone(id: String) {
        val e = byId(id) ?: return
        scope.launch {
            repo.update { d -> d.copy(events = d.events.map { if (it.id == id) it.copy(done = !it.done) else it }) }
            if (!e.done) {
                val list = eventsOn(e.date)
                if (list.size > 1 && list.all { it.done }) {
                    cheers++
                    sound(app.takt.platform.Sound.DayDone)
                    toast.show(tr("Все дела на день сделаны!"))
                    goodMoment()
                } else sound(app.takt.platform.Sound.Done)
                checkCostumes()
            }
        }
    }

    /**
     * A happy moment (a day closed, meeting takeaways ready). At the 3rd and the 20th the App Store is asked for its
     * rating window — after the joy has played out, never during a recording; the system decides whether to show it.
     */
    private suspend fun goodMoment() {
        val n = cal.settings.goodMoments + 1
        repo.update { it.copy(settings = it.settings.copy(goodMoments = n)) }
        val store = services.store ?: return
        if (n != 3 && n != 20) return
        kotlinx.coroutines.delay(2500)
        if (!recording) runCatching { store.askForReview() }
    }

    // ---------- Tik: days with done tasks and costumes ----------

    /** A costume won right now; the Tik screen and the day show it once. */
    var wonCostume by mutableStateOf<String?>(null)

    /** Days with done tasks as Tik counts them: never fewer than ever counted. */
    fun tikDays(data: CalendarData = cal): Int = maxOf(data.settings.tikDays, app.takt.logic.Stats.activeDays(data.events, today))

    /**
     * After a done event: the days add up and win Tik's next costume (once, kept for good). After a break of three
     * days or more the first tick of the day says «С возвращением» — no streak was lost, nothing to make up.
     */
    private suspend fun checkCostumes() {
        val days = tikDays()
        if (days > cal.settings.tikDays) repo.update { it.copy(settings = it.settings.copy(tikDays = maxOf(it.settings.tikDays, days))) }
        val doneToday = cal.events.count { it.done && it.date == today }
        val last = app.takt.logic.Stats.lastActiveBefore(cal.events, today)
        if (doneToday == 1 && last != null && last.daysUntil(today) >= 3) toast.show(tr("С возвращением! Тик рад тебя видеть"))
        val won = app.takt.ui.art.TikCostumes.all.filter { days >= it.days && it.key !in cal.settings.tikUnlocked }
        if (won.isEmpty()) return
        val best = won.last()
        repo.update { it.copy(settings = it.settings.copy(tikUnlocked = it.settings.tikUnlocked + won.map { w -> w.key })) }
        kotlinx.coroutines.delay(700)
        sound(app.takt.platform.Sound.DayDone)
        cheers++
        wonCostume = best.key
        val wear = alert.confirm(
            tr("Новый костюм для Тика!"),
            tr("{0} с делами — «{1}» твой.", Ru.plural(best.days, Ru.DAYS).replaceFirstChar { it.uppercase() }, best.name),
            tr("Надеть"),
            tr("Потом"),
        )
        if (wear) setCostume(best.key)
    }

    fun setCostume(key: String) {
        if (key.isNotEmpty() && key !in cal.settings.tikUnlocked) return
        scope.launch { repo.update { it.copy(settings = it.settings.copy(tikCostume = key)) } }
    }

    // ---------- «Страница дня»: the journal ----------

    /** The day the journal page shows. */
    var pageDay by mutableStateOf(clock.today())
    var pageError by mutableStateOf<String?>(null)
    var pageListening by mutableStateOf(false)
        private set
    /** Words heard so far while dictating into the page (shown live, appended at the end). */
    var pageHeard by mutableStateOf("")
        private set
    private var pageJob: Job? = null
    /** Grows after each dictation, so the page's text field takes the new text. */
    var pageDictations by mutableStateOf(0)
        private set

    fun page(d: LocalDate, all: CalendarData = cal): app.takt.domain.model.DayPage =
        all.pages.firstOrNull { it.date == d } ?: app.takt.domain.model.DayPage(d)

    /** A thought said aloud, on today's journal page with its minute. */
    private suspend fun keepNote(note: String) {
        val now = clock.minuteOfDay()
        val snap = repo.update { d ->
            val page = d.pages.firstOrNull { it.date == today }
            val text = app.takt.logic.Notes.append(page?.text.orEmpty(), now, note)
            d.copy(pages = if (page == null) d.pages + app.takt.domain.model.DayPage(today, text = text) else d.pages.map { if (it.date == today) it.copy(text = text) else it })
        }
        sound(app.takt.platform.Sound.Added)
        toast.show(tr("Записал в дневник: {0}", note.take(40))) { scope.launch { repo.restore(snap) } }
    }

    fun openPage(d: LocalDate, from: String) {
        pageDay = d
        pageError = null
        nav.push(Route.Page, from)
    }

    private fun editPage(d: LocalDate, f: (app.takt.domain.model.DayPage) -> app.takt.domain.model.DayPage) {
        scope.launch {
            repo.update { data ->
                val next = f(page(d, data))
                data.copy(pages = (data.pages.filter { it.date != d } + next).filter { !it.isEmpty }.sortedBy { it.date })
            }
        }
    }

    fun setMood(d: LocalDate, mood: Int) {
        val was = page(d).mood
        editPage(d) { it.copy(mood = if (was == mood) null else mood) }
        if (was != mood) sound(app.takt.platform.Sound.Done)
    }

    fun setPageText(d: LocalDate, text: String) = editPage(d) { it.copy(text = text.take(4000)) }

    fun addPagePhotos() {
        val d = pageDay
        scope.launch {
            val room = MAX_PAGE_PHOTOS - page(d).photos.size
            if (room <= 0) { pageError = tr("На странице помещается {0} фото.", MAX_PAGE_PHOTOS); return@launch }
            val picked = runCatching { services.files.pick(PickKind.PhotosAndVideos, multiple = true) }.getOrElse {
                pageError = tr("Не получилось прочитать фото. Выбери другое."); return@launch
            }
            if (picked.isEmpty()) return@launch
            if (picked.any { !it.mime.startsWith("image/") || it.size > 30L * 1024 * 1024 }) { pageError = tr("Подойдут фото до 30 МБ."); return@launch }
            val ids = mutableListOf<String>()
            try {
                for (f in picked.take(room)) { val id = newId(); repo.blobs.put(id, f.bytes); ids += id }
            } catch (e: Throwable) {
                pageError = tr("Не хватает места для фото."); return@launch
            }
            pageError = if (picked.size > room) tr("Добавлено {0}: на странице помещается {1} фото.", ids.size, MAX_PAGE_PHOTOS) else null
            editPage(d) { it.copy(photos = it.photos + ids) }
        }
    }

    fun removePagePhoto(d: LocalDate, id: String) {
        val snap = cal
        editPage(d) { it.copy(photos = it.photos - id) }
        toast.show(tr("Фото убрано")) { scope.launch { repo.update { snap } } }
    }

    /** Dictation straight into the page: what is said is added as a new line. */
    fun togglePageMic() {
        if (pageListening) { services.speech.stop(); return }
        val d = pageDay
        pageListening = true
        pageHeard = ""
        pageError = null
        pageJob = scope.launch {
            var final = ""
            try {
                services.speech.listen(app.takt.domain.text.Lang.speechLocale).collect { ev ->
                    when (ev) {
                        is SpeechEvent.Partial -> pageHeard = ev.text
                        is SpeechEvent.Final -> final = ev.text
                        is SpeechEvent.Failed -> pageError = ev.error.message
                        else -> {}
                    }
                }
            } finally {
                pageListening = false
                pageHeard = ""
            }
            val add = Ru.capitalize(final.trim())
            if (add.isNotEmpty()) {
                repo.update { data ->
                    val p = page(d, data)
                    val next = p.copy(text = listOf(p.text.trimEnd(), add).filter { it.isNotEmpty() }.joinToString("\n"))
                    data.copy(pages = (data.pages.filter { it.date != d } + next).sortedBy { it.date })
                }
                pageDictations++
            }
        }
    }

    fun stopPageMic() { if (pageListening) { pageJob?.cancel(); services.speech.stop() } }

    /** Evening nudge on the day screen: after 18:00, for today, until the page has something. */
    fun wantsPageNudge(d: LocalDate, data: CalendarData): Boolean =
        d == today && clock.minuteOfDay() >= 18 * 60 && page(d, data).isEmpty

    // ---------- quick actions (long press on a tile) ----------

    var quick by mutableStateOf<String?>(null)

    fun openQuick(id: String) { quick = id }
    fun closeQuick() { quick = null }

    fun recolor(id: String, color: EventColor) {
        scope.launch { repo.update { d -> d.copy(events = d.events.map { if (it.id == id) it.copy(color = color) else it }) } }
    }

    /** A tile dropped on another day. */
    fun moveToDay(id: String, to: LocalDate) {
        val e = byId(id) ?: return
        sound(app.takt.platform.Sound.Added)
        shiftDay(id, e.date.daysUntil(to))
    }

    /** «−15 мин», «+1 ч» in the quick actions. */
    fun nudge(id: String, minutes: Int) {
        val e = byId(id) ?: return
        val after = app.takt.logic.EditApply.apply(e, app.takt.domain.contracts.EditChange(listOf(id), app.takt.domain.contracts.EditKind.Shift, shiftMin = minutes)) ?: return
        if (Conflicts.invalid(after) != null) return
        scope.launch {
            val snap = repo.update { d -> d.copy(events = d.events.map { if (it.id == id) after else it }) }
            if (after.date != e.date) { quick = null; toast.show(tr("Перенесено на {0}", Ru.dayMonth(after.date))) { scope.launch { repo.restore(snap) } } }
        }
    }

    /** Moves an event by [days] keeping its time; «Отменить» brings it back. */
    fun shiftDay(id: String, days: Int) {
        val e = byId(id) ?: return
        val to = Days.shift(e.date, days)
        quick = null
        scope.launch {
            val snap = repo.update { d -> d.copy(events = d.events.map { if (it.id == id) it.copy(date = to) else it }) }
            toast.show(tr("Перенесено на {0}", Ru.dayMonth(to))) { scope.launch { repo.restore(snap) } }
        }
    }

    fun quickEdit(id: String, stickers: Boolean = false) {
        quick = null
        editEvent(id, "tile-$id")
        if (stickers) openStickers("stickers")
    }

    fun openDetail(id: String, from: String) = nav.push(Route.Detail(id), from)

    fun delete(id: String) {
        val e = byId(id) ?: return
        scope.launch {
            val following = e.seriesId.isNotEmpty() && cal.events.any { it.seriesId == e.seriesId && it.date > e.date } &&
                alert.confirm(tr("Повторяющееся дело"), tr("Удалить только это или это и все следующие?"), tr("Это и следующие"), tr("Только это"))
            val snap = repo.update { d -> if (following) Recurrence.deleteFollowing(d, e) else d.copy(events = d.events.filter { it.id != id }) }
            day = e.date
            nav.reset(Route.Day)
            sound(app.takt.platform.Sound.Removed)
            toast.show(tr("Дело удалено")) { scope.launch { repo.restore(snap) } }
        }
    }

    // ---------- meetings ----------

    /** The meeting open on the meeting screen. */
    var meetingId by mutableStateOf<String?>(null)
    var recSeconds by mutableStateOf(0)
    var recPartial by mutableStateOf("")
    var recLevel by mutableStateOf(0f)
    var recError by mutableStateOf<String?>(null)
    var summarizing by mutableStateOf(false)
    /** Notes of the parts already done by the AI while the meeting goes on. */
    var liveNotes by mutableStateOf<List<app.takt.domain.model.MeetingSummary>>(emptyList())
    private var recJob: Job? = null
    private var notesJob: Job? = null
    private val partNotes = mutableMapOf<Int, app.takt.domain.model.MeetingSummary>()
    /** The second of the open meeting to show (a search result or a quote); the transcript opens there. */
    var meetingFocus by mutableStateOf<Int?>(null)
    var meetingAnswer by mutableStateOf<Meetings.Answer?>(null)
    var asking by mutableStateOf(false)

    fun meetingFor(eventId: String, data: CalendarData = cal): app.takt.domain.model.Meeting? = data.meetings.firstOrNull { it.eventId == eventId }
    fun meeting(data: CalendarData = cal): app.takt.domain.model.Meeting? = data.meetings.firstOrNull { it.id == meetingId }

    /** The meeting of [eventId]; without an event, a new «Встреча» now, on the open day. */
    fun openMeeting(eventId: String?, from: String, at: Int? = null) {
        quick = null
        meetingFocus = at
        meetingAnswer = null
        scope.launch {
            var id = eventId
            if (id == null) {
                val now = clock.minuteOfDay()
                val e = TaktEvent(newId(), tr("Встреча"), today, (now / 5) * 5, 60, zone, symbol = EventSymbol.Screen, color = EventColor.Sky)
                repo.update { it.copy(events = it.events + e) }
                id = e.id
            }
            val existing = meetingFor(id)
            val mt = existing ?: app.takt.domain.model.Meeting(newId(), id).also { mt -> repo.update { it.copy(meetings = it.meetings + mt) } }
            meetingId = mt.id
            recError = null
            liveNotes = emptyList()
            partNotes.clear()
            nav.push(Route.Meeting, from)
            if (existing == null && eventId == null) startRecording()
        }
    }

    private suspend fun editMeeting(f: (app.takt.domain.model.Meeting) -> app.takt.domain.model.Meeting) {
        val id = meetingId ?: return
        repo.update { d -> d.copy(meetings = d.meetings.map { if (it.id == id) f(it) else it }) }
    }

    fun startRecording() {
        val rec = services.meeting ?: return run { recError = tr("Запись встреч работает на iPhone, iPad, Mac, Android и Windows.") }
        val av = rec.availability()
        if (av is Availability.Unavailable) { recError = av.reason; return }
        val mt = meeting() ?: return
        if (recording) return
        stopPlayback()
        val offset = mt.seconds
        recording = true; recPaused = false; recSeconds = offset; recPartial = ""; recError = null
        recFrom = clock.now().epochSeconds - offset
        refreshLive()
        services.keepAwake(true)
        sound(app.takt.platform.Sound.Added)
        val ticker = scope.launch { while (true) { kotlinx.coroutines.delay(1000); if (!recPaused) recSeconds++ } }
        recJob = scope.launch {
            try {
                rec.record(app.takt.domain.text.Lang.speechLocale).collect { ev ->
                    when (ev) {
                        is app.takt.domain.contracts.MeetingEvent.Partial -> recPartial = ev.text
                        is app.takt.domain.contracts.MeetingEvent.Piece -> {
                            recPartial = ""
                            if (ev.text.isNotBlank()) {
                                editMeeting { it.copy(pieces = it.pieces + app.takt.domain.model.MeetingPiece(offset + ev.at, ev.text.trim()), seconds = maxOf(it.seconds, offset + ev.at)) }
                                notesWhileRecording()
                            }
                        }
                        is app.takt.domain.contracts.MeetingEvent.Level -> recLevel = ev.value
                        is app.takt.domain.contracts.MeetingEvent.Audio -> saveMeetingAudio(ev, offset)
                        is app.takt.domain.contracts.MeetingEvent.Failed -> recError = ev.error.message
                        app.takt.domain.contracts.MeetingEvent.Started, is app.takt.domain.contracts.MeetingEvent.Progress -> {}
                    }
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                recError = tr("Запись прервалась. Уже сказанное сохранено.")
            } finally {
                ticker.cancel()
                recording = false; recPaused = false; recPartial = ""; recLevel = 0f
                services.keepAwake(false)
                refreshLive()
            }
            editMeeting { it.copy(seconds = maxOf(it.seconds, recSeconds)) }
            sound(app.takt.platform.Sound.Done)
            summarize()
        }
    }

    private suspend fun saveMeetingAudio(a: app.takt.domain.contracts.MeetingEvent.Audio, offset: Int) {
        if (a.bytes.isEmpty()) return
        val blob = newId()
        runCatching { repo.blobs.put(blob, a.bytes) }.onFailure { recError = tr("Не хватает места для аудио. Текст сохранён."); return }
        val mt = meeting() ?: return
        val name = tr("Запись встречи") + " " + Ru.numeric(today) + (if (offset > 0) " (" + Meetings.clock(offset) + ")" else "") + (if (a.mime.contains("wav")) ".wav" else ".m4a")
        repo.update { d ->
            d.copy(
                meetings = d.meetings.map { if (it.id == mt.id) it.copy(audio = blob, audioMime = a.mime, audioSize = a.bytes.size.toLong(), seconds = maxOf(it.seconds, offset + a.seconds)) else it },
                events = d.events.map { if (it.id == mt.eventId) it.copy(attachments = it.attachments + Attachment.File(blob, name, a.mime, a.bytes.size.toLong())) else it },
            )
        }
    }

    fun pauseRecording() {
        val rec = services.meeting ?: return
        if (!recording) return
        recPaused = !recPaused
        if (recPaused) rec.pause() else { rec.resume(); recFrom = clock.now().epochSeconds - recSeconds }
        refreshLive()
    }

    fun stopRecording() { if (recording) services.meeting?.stop() }

    fun markMoment() {
        if (!recording) return
        val at = recSeconds
        scope.launch { editMeeting { it.copy(marks = it.marks + at) } }
        toast.show(tr("Отмечено: {0}", Meetings.clock(at)))
    }

    /** The newest meeting with text, as the Home Screen widget shows it. */
    fun lastMeetingGlance(d: CalendarData): app.takt.platform.MeetingGlance? {
        val events = d.events.associateBy { it.id }
        val (mt, e) = d.meetings.filter { it.pieces.isNotEmpty() }.mapNotNull { mt -> events[mt.eventId]?.let { mt to it } }
            .maxWithOrNull(compareBy({ it.second.date }, { it.second.startMinute ?: 0 })) ?: return null
        val line = mt.summary?.takeaways?.firstOrNull() ?: mt.summary?.summary?.ifBlank { null } ?: mt.text.take(160)
        val open = mt.openActions.size
        return app.takt.platform.MeetingGlance(
            title = e.title.ifBlank { tr("Встреча") },
            date = Ru.dayMonth(e.date) + (e.startMinute?.let { " · " + Ru.time(it) } ?: ""),
            line = line,
            tasks = if (open > 0) tr("Открыто: {0}", Ru.plural(open, Ru.ACTIONS)) else if (mt.summary?.actions?.isNotEmpty() == true) tr("Все задачи сделаны") else "",
            eventId = e.id,
        )
    }

    // ---------- the week at a glance ----------

    /** The AI's few sentences about the shown period (keyed by its start), and whether it is writing now. */
    var reviewStory by mutableStateOf<Pair<LocalDate, String>?>(null)
        private set
    var reviewWriting by mutableStateOf(false)
        private set

    fun writeReview(p: app.takt.logic.Review.Period) {
        val model = meetingModel() ?: return
        if (reviewWriting || p.isEmpty) return
        reviewWriting = true
        scope.launch {
            val text = runCatching {
                app.takt.logic.Review.decode(model.json(app.takt.logic.Review.prompt(app.takt.domain.text.Lang.current), app.takt.logic.Review.text(p, cal), 400))
            }.getOrNull()
            reviewWriting = false
            if (text == null) toast.show(tr("ИИ не ответил. Попробуй ещё раз позже."))
            else { reviewStory = p.start to text; sound(app.takt.platform.Sound.Done) }
        }
    }

    /** True when an AI can write the meeting takeaways (the phone model or a connected cloud). */
    val meetingAiReady: Boolean get() = meetingModel() != null

    /** The phone model first (nothing leaves the phone, works offline), then the cloud the person connected. */
    private fun meetingModel(): app.takt.domain.contracts.JsonModel? =
        phoneModel?.takeIf { it.availability() is Availability.Available }
            ?: app.takt.logic.CloudModel(cloud(), services.http, timeoutMs = 60_000).takeIf { it.availability() is Availability.Available }

    // ---------- the model on the phone ----------
    var phoneAiState by mutableStateOf(services.phoneAi?.state())
        private set

    fun refreshPhoneAi() { phoneAiState = services.phoneAi?.state() }

    fun downloadPhoneAi() {
        val ai = services.phoneAi ?: return
        phoneAiState = app.takt.domain.contracts.PhoneAiState.Downloading(0f)
        ai.download(
            onProgress = { f -> phoneAiState = app.takt.domain.contracts.PhoneAiState.Downloading(f) },
            onDone = { err ->
                refreshPhoneAi()
                if (err != null) toast.show(err) else { toast.show(tr("ИИ на телефоне готов")); sound(app.takt.platform.Sound.Done) }
            },
        )
    }

    fun cancelPhoneAi() { services.phoneAi?.cancel(); refreshPhoneAi() }

    fun removePhoneAi() {
        val ai = services.phoneAi ?: return
        scope.launch {
            if (!alert.confirm(tr("Удалить модель?"), tr("Освободится {0} МБ. Скачать снова можно в любой момент.", ai.megabytes.toString()), tr("Удалить"), tr("Оставить"))) return@launch
            ai.remove(); refreshPhoneAi()
        }
    }

    /** Every ten minutes of talk the AI writes notes of that part, so the end is quick and the screen shows progress. */
    private fun notesWhileRecording() {
        val model = meetingModel() ?: return
        val mt = meeting() ?: return
        val parts = Meetings.chunks(mt.pieces)
        // Only parts that are over (a newer part has begun).
        val ready = parts.dropLast(1).withIndex().filter { it.index !in partNotes }
        if (ready.isEmpty() || notesJob?.isActive == true) return
        notesJob = scope.launch {
            for ((i, part) in ready) {
                val notes = runCatching { Meetings.decode(model.json(Meetings.partPrompt(app.takt.domain.text.Lang.current), Meetings.partText(part, mt.marks), 700), model.name) }.getOrNull() ?: continue
                partNotes[i] = notes
                liveNotes = partNotes.entries.sortedBy { it.key }.map { it.value }
            }
        }
    }

    /** Takeaways at the end: the AI when connected (part by part, then together), else the rules. */
    fun summarize() {
        val mt = meeting() ?: return
        if (mt.pieces.isEmpty()) return
        summarizing = true
        scope.launch {
            val rules = Meetings.rules(mt)
            val model = meetingModel()
            val lang = app.takt.domain.text.Lang.current
            val result = if (model == null) null else runCatching {
                notesJob?.join()
                val parts = Meetings.chunks(mt.pieces)
                val notes = parts.mapIndexed { i, part ->
                    partNotes[i] ?: Meetings.decode(model.json(Meetings.partPrompt(lang), Meetings.partText(part, mt.marks), 700), model.name)
                }.filterNotNull()
                if (notes.size == 1 && parts.size == 1) notes.single()
                else Meetings.decode(
                    model.json(
                        Meetings.finalPrompt(lang),
                        notes.mapIndexed { i, n -> "Part ${i + 1}: ${n.summary}\nTakeaways: ${n.takeaways.joinToString("; ")}\nActions: ${n.actions.joinToString("; ")}" }.joinToString("\n\n") +
                            "\n\nMarked as important:\n" + Meetings.sentences(mt.pieces).filter { s -> mt.marks.any { it in (s.at - 20)..(s.at + 70) } }.joinToString("\n") { it.text },
                        1500,
                    ),
                    model.name,
                )
            }.getOrNull()
            // The AI could not answer (no internet for the cloud): the rules on the device, and a word about it.
            if (model != null && result == null) toast.show(tr("ИИ не ответил — итоги собраны на телефоне. «Написать пересказ» попробует ещё раз."))
            editMeeting { it.copy(summary = result ?: rules) }
            summarizing = false
            if ((result ?: rules).takeaways.isNotEmpty()) goodMoment()
        }
    }

    /**
     * «Спросить о встрече»: the sentences with the question's words are found on the phone; with an AI (on the phone
     * first) they also get a short answer. Only those sentences go to the AI, so a long meeting stays fast.
     */
    fun askMeeting(question: String) {
        val mt = meeting() ?: return
        val q = question.trim()
        if (q.isEmpty() || asking) return
        val quotes = Meetings.find(mt, q)
        meetingAnswer = Meetings.Answer(q, "", quotes)
        val model = meetingModel() ?: return
        if (quotes.isEmpty()) return
        asking = true
        scope.launch {
            val lines = Meetings.find(mt, q, max = 12)
            val text = runCatching { Meetings.decodeAnswer(model.json(Meetings.askPrompt(app.takt.domain.text.Lang.current), Meetings.askText(mt, q, lines), 300)) }.getOrNull()
            if (meetingAnswer?.question == q && text != null) meetingAnswer = Meetings.Answer(q, text, quotes, model.name)
            asking = false
        }
    }

    /** Ticks a task of a meeting off (or back on). */
    fun toggleAction(meetingId: String, action: String) {
        scope.launch {
            var nowDone = false
            repo.update { d ->
                d.copy(meetings = d.meetings.map { mt ->
                    if (mt.id != meetingId) mt
                    else if (action in mt.doneActions) mt.copy(doneActions = mt.doneActions - action)
                    else { nowDone = true; mt.copy(doneActions = mt.doneActions + action) }
                })
            }
            if (nowDone) sound(app.takt.platform.Sound.Done)
        }
    }

    /** A task from the meeting goes through the usual phrase review, so its day and time are checked. */
    fun actionToCalendar(text: String) {
        phrase = text
        nav.push(Route.Voice, "meeting")
        parsePhrase()
    }

    fun setHandNotes(text: String) { scope.launch { editMeeting { it.copy(handNotes = text.take(20_000)) } } }

    /** Apple Pencil: the page goes to the attachments, its text (recognised on the device) to the notes. */
    fun writeByHand(eventId: String) {
        val pad = services.pencil ?: return
        pad.open(tr("Заметки от руки")) { png -> if (png != null) scope.launch { addHandwriting(eventId, png) } }
    }

    private suspend fun addHandwriting(eventId: String, png: ByteArray) {
        val blob = newId()
        runCatching { repo.blobs.put(blob, png) }.onFailure { toast.show(tr("Не хватает места для рисунка.")); return }
        repo.update { d -> d.copy(events = d.events.map { if (it.id == eventId) it.copy(attachments = it.attachments + Attachment.File(blob, tr("Заметка от руки") + ".png", "image/png", png.size.toLong())) else it }) }
        var text = ""
        runCatching {
            services.ocr.recognize(png, "image/png").collect { ev -> if (ev is app.takt.domain.contracts.OcrEvent.Done) text = ev.text }
        }
        if (text.isBlank()) { toast.show(tr("Рисунок сохранён в материалах события.")); return }
        val mt = meetingFor(eventId)
        if (mt != null) {
            repo.update { d -> d.copy(meetings = d.meetings.map { if (it.id == mt.id) it.copy(handNotes = (it.handNotes + "\n" + text).trim()) else it }) }
        } else {
            repo.update { d -> d.copy(events = d.events.map { if (it.id == eventId) it.copy(note = (it.note + "\n" + text).trim().take(2000)) else it }) }
        }
        toast.show(tr("Текст с рисунка добавлен в заметки."))
    }

    fun shareMeeting() {
        val mt = meeting() ?: return
        val e = byId(mt.eventId)
        // The free version signs what it shares: every shared summary tells others where it came from.
        val footer = if (plusOwned.isEmpty()) "\n\n---\n" + Meetings.footer() + "\n" else ""
        val text = Meetings.markdown(mt, e).trimEnd() + "\n" + footer
        val preview = text.lines().take(12).joinToString("\n") + (if (footer.isNotEmpty()) "\n\n" + Meetings.footer() else "")
        scope.launch { services.files.share(preview, (e?.title ?: tr("Встреча")) + " " + Ru.numeric(e?.date ?: today) + ".md", "text/markdown", text.encodeToByteArray()) }
    }

    // ---------- listening to a meeting ----------

    /** The meeting's sound is playing; [playAt] is the second of the whole meeting, [playTotal] its length. */
    var playing by mutableStateOf(false)
        private set
    var playAt by mutableStateOf(0.0)
        private set
    var playTotal by mutableStateOf(0.0)
        private set
    var playRate by mutableStateOf(1f)
        private set
    /** The meeting whose sound is loaded, its parts with their lengths, and the part in the player now. */
    private var playFor: String? = null
    private var playParts: List<Pair<Attachment.File, Double>> = emptyList()
    private var playPart = -1
    private var playJob: Job? = null
    private var playLoad: Job? = null

    val canPlay: Boolean get() = services.player != null

    /** The parts of the meeting's sound with their lengths (each loaded once to learn it). */
    private suspend fun playParts(mt: app.takt.domain.model.Meeting): List<Pair<Attachment.File, Double>> {
        if (playFor == mt.id && playParts.isNotEmpty()) return playParts
        val player = services.player ?: return emptyList()
        val parts = meetingAudio(mt).mapNotNull { f ->
            val bytes = repo.blobs.get(f.blobId) ?: return@mapNotNull null
            player.load(bytes, f.name)?.let { f to it }
        }
        playFor = mt.id
        playParts = parts
        playPart = if (parts.isEmpty()) -1 else parts.lastIndex
        playTotal = parts.sumOf { it.second }
        return parts
    }

    /** Plays the open meeting from [second] (a transcript line), or goes on from where it stopped. */
    fun playMeeting(second: Double? = null) {
        val player = services.player ?: return
        val mt = meeting() ?: return
        if (recording) return
        playLoad?.cancel()
        playLoad = scope.launch {
            val parts = playParts(mt)
            if (parts.isEmpty()) { toast.show(tr("Аудио этой встречи не открывается.")); return@launch }
            var from = (second ?: playAt.takeIf { it < playTotal - 0.5 } ?: 0.0).coerceIn(0.0, playTotal)
            var i = 0
            while (i < parts.lastIndex && from >= parts[i].second) { from -= parts[i].second; i++ }
            if (i != playPart) {
                val bytes = repo.blobs.get(parts[i].first.blobId) ?: return@launch
                player.load(bytes, parts[i].first.name) ?: return@launch
                playPart = i
            }
            player.play(from, playRate)
            playing = true
            playAt = parts.take(i).sumOf { it.second } + from
            follow()
        }
    }

    /** Moves the second shown with the player; at the end of a part the next one goes on. */
    private fun follow() {
        val player = services.player ?: return
        playJob?.cancel()
        playJob = scope.launch {
            while (playing) {
                kotlinx.coroutines.delay(200)
                val start = playParts.take(playPart.coerceAtLeast(0)).sumOf { it.second }
                if (player.isPlaying()) { playAt = start + player.position(); continue }
                // Stopped before the end (a call, headphones out): paused where it was.
                if (player.position() < (playParts.getOrNull(playPart)?.second ?: 0.0) - 0.6) { playing = false; break }
                if (playPart in 0 until playParts.lastIndex) {
                    val next = playParts[playPart + 1]
                    val bytes = repo.blobs.get(next.first.blobId)
                    if (bytes != null && player.load(bytes, next.first.name) != null) {
                        playPart++
                        player.play(0.0, playRate)
                        continue
                    }
                }
                playing = false
                playAt = 0.0
            }
        }
    }

    fun pausePlayback() {
        if (!playing) return
        services.player?.pause()
        playing = false
        playJob?.cancel()
    }

    fun togglePlayback() { if (playing) pausePlayback() else playMeeting() }

    /** 1× → 1,5× → 2× → 1×: one button, the meeting goes on at the new speed. */
    fun cyclePlayRate() {
        playRate = when (playRate) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f }
        if (playing) playMeeting(playAt)
    }

    /** Leaving the meeting (or starting a recording) stops the sound and frees it. */
    fun stopPlayback() {
        playLoad?.cancel(); playJob?.cancel()
        playing = false
        playAt = 0.0
        playFor = null; playParts = emptyList(); playPart = -1; playTotal = 0.0
        services.player?.close()
    }

    // ---------- sound files to text ----------

    /** Reading a sound file: seconds done of all; null when nothing is being read. */
    var transcribing by mutableStateOf<Pair<Int, Int>?>(null)
    private var transcribeJob: Job? = null

    /** True when a sound file can be turned into text here (iPhone, iPad, Mac). */
    val canTranscribe: Boolean get() = services.meeting?.transcribesFiles == true

    /** The sound files of a meeting: its recording parts (in the event's materials) in order. */
    fun meetingAudio(mt: app.takt.domain.model.Meeting, data: CalendarData = cal): List<Attachment.File> {
        val files = data.events.firstOrNull { it.id == mt.eventId }?.attachments.orEmpty().filterIsInstance<Attachment.File>()
            .filter { it.mime.startsWith("audio/") || it.blobId == mt.audio }
        return files.ifEmpty { if (mt.audio.isNotEmpty()) listOf(Attachment.File(mt.audio, tr("Запись встречи") + ".m4a", mt.audioMime, mt.audioSize)) else emptyList() }
    }

    /** «Расшифровать заново»: the meeting's sound read again; the new text replaces the old one only as it comes. */
    fun retranscribe() {
        val mt = meeting() ?: return
        val files = meetingAudio(mt)
        if (files.isEmpty() || transcribing != null) return
        scope.launch {
            if (mt.pieces.isNotEmpty() && !alert.confirm(tr("Расшифровать заново?"), tr("Текст встречи прочитается из аудио ещё раз, итоги соберутся снова. Отметки останутся."), tr("Расшифровать"), tr("Оставить"))) return@launch
            transcribe(mt.id, files)
        }
    }

    /** «Расшифровать аудиофайл»: a voice memo or a recording from another app becomes a meeting with text. */
    fun importAudio() {
        scope.launch {
            val f = runCatching { services.files.pick(app.takt.domain.contracts.PickKind.Audio, multiple = false) }.getOrNull()?.firstOrNull() ?: return@launch
            receiveAudio(f.name, f.bytes)
        }
    }

    /** A sound file shared to Takt or picked: a new meeting today, the file in its materials, then the text. */
    fun receiveAudio(name: String, bytes: ByteArray) {
        if (repo.state.value != app.takt.data.LoadState.Ready) { pendingAudio = name to bytes; return }
        if (!canTranscribe) { toast.show(tr("Расшифровка аудио работает на iPhone, iPad и Mac.")); return }
        if (bytes.isEmpty()) return
        scope.launch {
            val blob = newId()
            runCatching { repo.blobs.put(blob, bytes) }.onFailure { toast.show(tr("Не хватает места для аудио.")); return@launch }
            val mime = app.takt.platform.mimeFromName(name).takeIf { it.startsWith("audio/") } ?: "audio/mp4"
            val file = Attachment.File(blob, name, mime, bytes.size.toLong())
            val title = name.substringBeforeLast('.').replace('_', ' ').trim().take(60).ifBlank { tr("Встреча") }
            val now = clock.minuteOfDay()
            val e = TaktEvent(newId(), title, today, (now / 5) * 5, 30, zone, symbol = EventSymbol.Screen, color = EventColor.Sky, attachments = listOf(file))
            val mt = app.takt.domain.model.Meeting(newId(), e.id, audio = blob, audioMime = mime, audioSize = bytes.size.toLong())
            repo.update { it.copy(events = it.events + e, meetings = it.meetings + mt) }
            quick = null
            meetingId = mt.id
            meetingFocus = null
            meetingAnswer = null
            recError = null
            nav.push(Route.Meeting, "meetings")
            transcribe(mt.id, listOf(file))
        }
    }

    fun cancelTranscribe() { transcribeJob?.cancel() }

    private fun transcribe(id: String, files: List<Attachment.File>) {
        val rec = services.meeting?.takeIf { it.transcribesFiles } ?: return
        if (transcribeJob?.isActive == true) return
        recError = null
        transcribing = 0 to 0
        transcribeJob = scope.launch {
            val pieces = mutableListOf<app.takt.domain.model.MeetingPiece>()
            var offset = 0
            var failed: String? = null
            suspend fun edit(f: (app.takt.domain.model.Meeting) -> app.takt.domain.model.Meeting) = repo.update { d -> d.copy(meetings = d.meetings.map { if (it.id == id) f(it) else it }) }
            try {
                for (file in files) {
                    val bytes = repo.blobs.get(file.blobId) ?: continue
                    var total = 0
                    rec.transcribe(bytes, file.name, app.takt.domain.text.Lang.speechLocale).collect { ev ->
                        when (ev) {
                            is app.takt.domain.contracts.MeetingEvent.Piece -> if (ev.text.isNotBlank()) {
                                pieces += app.takt.domain.model.MeetingPiece(offset + ev.at, ev.text.trim())
                                val list = pieces.toList()
                                edit { it.copy(pieces = list, summary = null, seconds = maxOf(it.seconds, offset + ev.at)) }
                            }
                            is app.takt.domain.contracts.MeetingEvent.Progress -> {
                                total = ev.total
                                transcribing = (offset + ev.done) to maxOf(offset + ev.total, offset + ev.done)
                            }
                            is app.takt.domain.contracts.MeetingEvent.Failed -> failed = ev.error.message
                            else -> {}
                        }
                    }
                    offset += total
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) { transcribing = null; if (pieces.isNotEmpty()) summarizeAfterText(id); throw e }
                failed = tr("Не удалось расшифровать аудио.")
            }
            transcribing = null
            if (offset > 0) edit { it.copy(seconds = maxOf(it.seconds, offset)) }
            when {
                pieces.isNotEmpty() -> { sound(app.takt.platform.Sound.Done); summarizeAfterText(id) }
                failed != null -> recError = failed
                else -> recError = tr("В аудио не нашлось речи.")
            }
        }
    }

    private fun summarizeAfterText(id: String) { if (meetingId == id) summarize() }

    fun deleteMeeting() {
        val mt = meeting() ?: return
        scope.launch {
            if (!alert.confirm(tr("Удалить запись?"), tr("Расшифровка и итоги встречи исчезнут. Аудио останется в материалах события."), tr("Удалить"), tr("Оставить"))) return@launch
            val snap = repo.update { d -> d.copy(meetings = d.meetings.filter { it.id != mt.id }) }
            meetingId = null
            back()
            toast.show(tr("Запись удалена")) { scope.launch { repo.restore(snap) } }
        }
    }

    // ---------- editor ----------

    /** The open date or time picker sheet. */
    var picker by mutableStateOf<app.takt.ui.components.Picker?>(null)

    fun pickDate() {
        val d = draft ?: return
        picker = app.takt.ui.components.Picker.Date(Ru.parseDate(d.date, today.year), today) { v -> updateDraft { it.copy(date = Ru.numeric(v)) } }
    }

    fun pickTime() {
        val d = draft ?: return
        picker = app.takt.ui.components.Picker.Time(Ru.parseTime(d.start)) { v -> updateDraft { it.copy(start = Ru.time(v), flexible = false) } }
    }

    var draft by mutableStateOf<EditorDraft?>(null)
    var editorError by mutableStateOf<String?>(null)

    private fun draftOf(e: TaktEvent, isNew: Boolean) = EditorDraft(
        event = e, isNew = isNew, title = e.title, date = Ru.numeric(e.date),
        start = e.startMinute?.let(Ru::time) ?: "", duration = e.durationMin.toString(), flexible = e.startMinute == null, note = e.note,
    )

    /** The plan item being changed in the editor (one editor for everything); null for calendar events. */
    var reviewEdit by mutableStateOf<Int?>(null)
        private set

    /** The pencil on «Проверь план»: the same editor, and «Готово» puts the changes back into the plan. */
    fun editReviewItem(i: Int) {
        val it = review.items.getOrNull(i) ?: return
        count { u -> u.copy(corrections = u.corrections + 1) }
        draft = EditorDraft(
            event = it.event, isNew = true, title = it.title, date = it.date, start = it.start, duration = it.duration,
            flexible = it.start.isBlank(), note = it.event.note, repeat = it.repeat,
        )
        reviewEdit = i
        editorError = null
        nav.push(Route.Edit, "review$i")
    }

    fun newEvent() {
        reviewEdit = null
        draft = draftOf(blank(), isNew = true)
        editorError = null
        fromAdd(Route.Edit)
    }

    fun editEvent(id: String, from: String) {
        val e = byId(id) ?: return
        reviewEdit = null
        draft = draftOf(e, isNew = false)
        editorError = null
        nav.push(Route.Edit, from)
    }

    fun seriesOf(e: TaktEvent): app.takt.domain.model.Series? = Recurrence.seriesOf(cal, e)

    /** «Больше не повторять»: [id] stays, later occurrences go. */
    fun stopRepeat(id: String) {
        val e = byId(id) ?: return
        scope.launch {
            val snap = repo.update { Recurrence.stopAfter(it, e) }
            draft = draft?.let { d -> d.copy(event = d.event.copy(seriesId = e.seriesId)) }
            toast.show(tr("Повтор остановлен")) { scope.launch { repo.restore(snap) } }
        }
    }

    /** New occurrences of repeating events as days pass (cheap when nothing is due). */
    fun fillSeries() {
        val end = Days.shift(today, Recurrence.HORIZON)
        if (cal.series.none { s -> s.filledTo < (s.repeat.until?.let { minOf(it, end) } ?: end) }) return
        scope.launch { repo.update { Recurrence.fill(it, today, ::newId) } }
    }

    fun updateDraft(f: (EditorDraft) -> EditorDraft) { draft = draft?.let(f); editorError = null }
    fun updateDraftEvent(f: (TaktEvent) -> TaktEvent) = updateDraft { it.copy(event = f(it.event)) }

    fun saveDraft() {
        val d = draft ?: return
        val date = Ru.parseDate(d.date, today.year) ?: return run { editorError = tr("Выбери дату в формате ДД.ММ.ГГГГ.") }
        val dur = d.duration.trim().toIntOrNull() ?: return run { editorError = tr("Длительность от 1 до 1440 минут.") }
        val start = if (d.flexible) null else Ru.parseTime(d.start) ?: return run { editorError = tr("Укажи начало или выбери «Без времени».") }
        val e = d.event.copy(title = d.title.trim(), date = date, startMinute = start, durationMin = dur, note = d.note)
        Conflicts.invalid(e)?.let { editorError = it; return }
        reviewEdit?.let { i ->
            val durBefore = review.items.getOrNull(i)?.duration?.toIntOrNull() ?: dur
            // Back into the plan: nothing is saved until «Сохранить план».
            updateReviewItem(i) { r ->
                r.copy(
                    event = d.event.copy(note = d.note), title = d.title.trim(), date = Ru.numeric(date),
                    start = start?.let(Ru::time) ?: "", duration = dur.toString(), repeat = d.repeat,
                    proposed = r.proposed && start != null && start == Ru.parseTime(r.start),
                    movedToTomorrow = r.movedToTomorrow && start != null && start == Ru.parseTime(r.start) && Ru.numeric(date) == r.date,
                    durationNamed = r.durationNamed || dur.toString() != r.duration,
                    durationSource = if (dur.toString() != r.duration) app.takt.logic.Durations.Source.Said else r.durationSource,
                )
            }
            reviewItemDurationChanged(d.title.trim(), durBefore, dur)
            // The draft and the mark stay until the next editor: the closing editor still draws them.
            back()
            return
        }
        scope.launch {
            var e = e
            val other = Conflicts.overlap(e, cal.events)
            if (other != null) {
                // The safe way out comes first: the nearest free time; leaving both overlapping is a choice, not the default.
                val free = Conflicts.freeSlot(e, cal.events, nowMinute = if (e.date == today) clock.minuteOfDay() else null)
                val text = tr("В {0} уже есть «{1}» — «{2}» наложится на него.", Ru.range(other), other.title, e.title) + " " +
                    (free?.let { tr("Ближайшее свободное — {0}.", Ru.time(it)) } ?: tr("В этот день нет свободного окна такой длины."))
                val answer = if (free != null) alert.choose(tr("Это время занято"), text, tr("Поставить на {0}", Ru.time(free)), tr("Оставить оба"), tr("Изменить время"))
                    else if (alert.confirm(tr("Это время занято"), text, tr("Оставить оба"))) 1 else null
                when (answer) {
                    0 -> e = e.copy(startMinute = free)
                    1 -> {}
                    else -> return@launch
                }
            }
            val isNew = cal.events.none { it.id == e.id }
            val before = byId(e.id)
            val following = before != null && e.seriesId.isNotEmpty() && cal.events.any { it.seriesId == e.seriesId && it.date > before.date } &&
                (before.title != e.title || before.startMinute != e.startMinute || before.durationMin != e.durationMin || before.color != e.color ||
                    before.symbol != e.symbol || before.note != e.note || before.people != e.people) &&
                alert.confirm(tr("Повторяющееся дело"), tr("Изменить только это или это и все следующие?"), tr("Это и следующие"), tr("Только это"))
            repo.update { c ->
                val saved = when {
                    following && before != null -> Recurrence.applyFollowing(c, before, e)
                    c.events.any { it.id == e.id } -> c.copy(events = c.events.map { if (it.id == e.id) e else it })
                    else -> c.copy(events = c.events + e)
                }
                if (d.repeat != null && e.seriesId.isEmpty()) Recurrence.start(saved, e, d.repeat, today, ::newId) else saved
            }
            if (isNew) sound(app.takt.platform.Sound.Added)
            day = e.date
            draft = null
            planDraft = planDraft.copy(editor = null, editorItem = null, at = clock.now().epochSeconds)
            nav.reset(Route.Day)
            if (isNew && e.startMinute != null) offerReminders()
        }
    }

    // ---------- attachments ----------

    var filesError by mutableStateOf<String?>(null)

    fun addLink(text: String): Boolean {
        val url = text.trim()
        if (!app.takt.data.CalendarCodec.isWebUrl(url)) { filesError = tr("Введи полную ссылку с https:// или http://."); return false }
        val d = draft ?: return false
        if (d.event.attachments.any { it is Attachment.Link && it.url == url }) { filesError = tr("Эта ссылка уже есть."); return false }
        updateDraftEvent { it.copy(attachments = it.attachments + Attachment.Link(url)) }
        filesError = null
        return true
    }

    fun pickMedia() {
        scope.launch {
            val picked = runCatching { services.files.pick(PickKind.PhotosAndVideos, multiple = true) }.getOrElse {
                filesError = tr("Не получилось прочитать файл. Выбери другой."); return@launch
            }
            if (picked.isEmpty()) return@launch
            val ok = Regex("^(image/(png|jpeg|webp|gif)|video/(mp4|webm|ogg|quicktime))$")
            if (picked.any { !ok.matches(it.mime) || it.size > 100L * 1024 * 1024 }) { filesError = tr("Подойдут фото и видео до 100 МБ каждое."); return@launch }
            val added = mutableListOf<Attachment.File>()
            try {
                for (f in picked) {
                    val id = newId()
                    repo.blobs.put(id, f.bytes)
                    added += Attachment.File(id, f.name, f.mime, f.size)
                }
            } catch (e: Throwable) {
                filesError = tr("Не хватает места для файла. Освободи память и попробуй снова."); return@launch
            }
            filesError = null
            updateDraftEvent { it.copy(attachments = it.attachments + added) }
        }
    }

    fun removeAttachment(index: Int) = updateDraftEvent { it.copy(attachments = it.attachments.filterIndexed { i, _ -> i != index }) }

    fun openAttachment(a: Attachment) {
        when (a) {
            is Attachment.Link -> services.files.openUrl(a.url)
            is Attachment.File -> scope.launch {
                val bytes = repo.blobs.get(a.blobId) ?: return@launch toast.show(tr("Файл не найден в хранилище."))
                services.files.open(a.name, a.mime, bytes)
            }
        }
    }

    // ---------- stickers ----------

    var decalSel by mutableStateOf<String?>(null)
    var stickerError by mutableStateOf<String?>(null)

    fun openStickers(from: String) {
        decalSel = draft?.event?.decals?.lastOrNull()?.id
        stickerError = null
        nav.push(Route.Stickers, from)
    }

    private fun decals(f: (List<Decal>) -> List<Decal>) = updateDraftEvent { it.copy(decals = f(it.decals)) }

    fun addDecal(k: String) {
        val list = draft?.event?.decals ?: return
        val id = newId()
        val next = StickerOps.add(list, k, id) ?: return run { stickerError = tr("На плитке уже {0} наклеек. Удали лишнюю, чтобы добавить новую.", StickerOps.MAX) }
        decals { next }
        decalSel = id
        stickerError = null
    }

    fun selectDecal(id: String) { decalSel = id }
    fun moveDecal(x: Double, y: Double) { decalSel?.let { id -> decals { StickerOps.move(it, id, x, y) } } }
    fun nudgeDecal(dx: Double, dy: Double) { decalSel?.let { id -> decals { StickerOps.nudge(it, id, dx, dy) } } }
    fun resizeDecal(dir: Int) { decalSel?.let { id -> decals { StickerOps.resize(it, id, dir) } } }
    fun rotateDecal(dir: Int) { decalSel?.let { id -> decals { StickerOps.rotate(it, id, dir) } } }
    fun removeDecal() {
        val id = decalSel ?: return
        decals { l -> l.filter { it.id != id } }
        decalSel = draft?.event?.decals?.lastOrNull()?.id
    }
    fun clearDecals() { decals { emptyList() }; decalSel = null }

    fun uploadSticker() {
        scope.launch {
            val f = runCatching { services.files.pick(PickKind.StickerImage, multiple = false) }.getOrNull()?.firstOrNull() ?: return@launch
            if (f.mime !in setOf("image/png", "image/jpeg", "image/webp") || f.size > 12L * 1024 * 1024) {
                stickerError = tr("Выбери PNG, JPEG или WebP до 12 МБ."); return@launch
            }
            val bmp = decodeImage(f.bytes) ?: return@launch run { stickerError = tr("Файл повреждён. Выбери другой снимок.") }
            val id = newId()
            runCatching { repo.blobs.put(id, f.bytes) }.onFailure { stickerError = tr("Не хватает места для наклейки."); return@launch }
            images.put(id, bmp)
            repo.update { it.copy(stickers = it.stickers + CustomSticker(id, bmp.width, bmp.height)) }
            addDecal("img:$id")
        }
    }

    // ---------- voice and review ----------

    var phrase by mutableStateOf("")
    var voiceError by mutableStateOf<String?>(null)

    /** The question last asked by voice («Когда я свободен в пятницу?»); its day shows the answer on top. */
    var answer by mutableStateOf<app.takt.logic.Ask.Question?>(null)

    /** Free windows of [date] for the answer; today they start from now. */
    fun freeWindows(date: LocalDate): List<app.takt.logic.Ask.Window> =
        app.takt.logic.Ask.free(cal.events, date, if (date == today) clock.minuteOfDay() else null)

    /** A tap on a free window: the voice screen with its time filled in, on that day. */
    fun planAt(date: LocalDate, minute: Int) {
        day = date
        answer = null
        phrase = Ru.time(minute) + " "
        voiceError = null
        nav.push(Route.Voice, "answer")
    }
    var listening by mutableStateOf(false)
        private set
    private var listenJob: Job? = null
    /** The open model on the phone, when this phone has one. */
    val phoneModel: app.takt.logic.PhoneModel? = services.phoneAi?.let { app.takt.logic.PhoneModel(it) }
    /** Layer 1 (rules) always; layer 2 (on-device model) when the rules are unsure and the person allows it. */
    val interpreter = app.takt.logic.LayeredInterpreter(
        services.interpreter,
        { listOfNotNull(services.localModel, phoneModel, serverModel, app.takt.logic.CloudModel(cloud(), services.http)) },
        { cal.settings.smartParsing },
        // The AI of Takt is asked only when the rules are unsure: fewer requests, less cost, fewer phrases leave.
        always = { model -> model.onDevice || (model is app.takt.logic.CloudModel && cloud().everyPhrase) },
    )
    /** True while the phrase is being parsed (the model can take a few seconds). */
    var thinking by mutableStateOf(false)
        private set
    var review by mutableStateOf(ReviewState())
    var reviewError by mutableStateOf<String?>(null)

    fun openVoice(typed: Boolean = false) {
        // An unsaved plan is never overwritten silently: continue it, or start again after a clear choice.
        if (planDraft.hasWork) {
            scope.launch {
                when (alert.choose(tr("У тебя остался незавершённый план"), draftSummary(planDraft), tr("Продолжить"), tr("Начать заново"), tr("Отмена"))) {
                    0 -> continueDraft()
                    1 -> { planDraft = PlanDraft(at = clock.now().epochSeconds); startVoice(typed) }
                    else -> {}
                }
            }
            return
        }
        startVoice(typed)
    }

    private fun startVoice(typed: Boolean) {
        phrase = ""
        voiceError = null
        typeFirst = typed
        fromAdd(Route.Voice)
    }

    fun toggleMic() {
        if (listening) { services.speech.stop(); return }
        val av = services.speech.availability()
        if (av is Availability.Unavailable) { voiceError = av.reason; return }
        val before = phrase.trim()
        voiceError = null
        listening = true
        var heard = false
        var failed = false
        listenJob = scope.launch {
            try {
                services.speech.listen(app.takt.domain.text.Lang.speechLocale).collect { ev ->
                    when (ev) {
                        is SpeechEvent.Partial -> phrase = (before + " " + ev.text).trim()
                        is SpeechEvent.Final -> { phrase = (before + " " + ev.text).trim(); heard = ev.text.isNotBlank() }
                        is SpeechEvent.Failed -> { failed = true; count { it.copy(voiceErrors = it.voiceErrors + 1) }; voiceError = when (ev.error) {
                            app.takt.domain.contracts.SpeechError.Denied -> tr("Без микрофона можно написать текстом. Включить его: Настройки › Такт › Микрофон.")
                            app.takt.domain.contracts.SpeechError.NoSpeech -> tr("Ничего не услышал. Скажи ещё раз или напиши текстом.")
                            else -> ev.error.message + tr(" Можно написать текстом.")
                        } }
                        SpeechEvent.Listening -> {}
                    }
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                voiceError = tr("Не удалось распознать речь. Можно написать текстом.")
            } finally {
                listening = false
            }
            // Said and paused: go straight to the review, as with the system dictation.
            if (heard && !failed && cal.settings.voiceAuto && nav.current == Route.Voice) scope.launch { parsePhrase() }
        }
    }

    /** Opens the voice screen; with «voiceAuto» it starts listening by itself (long press on «+» too). */
    fun quickVoice() {
        if (!nav.current.isRoot || nav.current == Route.Start) return
        phrase = ""
        voiceError = null
        typeFirst = false
        nav.push(Route.Voice, "add")
    }

    /** Off also forgets the remembered lengths: nothing learned stays behind the switch. */
    fun setLearnDurations(on: Boolean) {
        scope.launch { repo.update { it.copy(settings = it.settings.copy(learnDurations = on, durationRules = if (on) it.settings.durationRules else emptyMap())) } }
    }

    fun setVoiceAuto(on: Boolean) {
        scope.launch { repo.update { it.copy(settings = it.settings.copy(voiceAuto = on)) } }
    }

    fun stopListening() {
        listenJob?.cancel()
        listenJob = null
        listening = false
    }

    fun parsePhrase() {
        stopListening()
        // «Запомни: …» goes to today's journal page at once, with «Отменить».
        app.takt.logic.Notes.extract(phrase)?.let { note ->
            phrase = ""
            if (onboarding) finishOnboarding()
            nav.reset(Route.Day)
            scope.launch { keepNote(note) }
            return
        }
        // «Когда я свободен в пятницу?», «Что у меня завтра?»: the day opens with the answer, nothing changes.
        app.takt.logic.Ask.parse(phrase, today)?.let { q ->
            phrase = ""
            day = q.date
            answer = q
            if (onboarding) finishOnboarding()
            nav.reset(Route.Day)
            return
        }
        // «Поставь фон мята» changes only the look, so it applies at once with «Отменить».
        app.takt.ui.theme.Backdrop.fromPhrase(phrase)?.let { b ->
            setBackground(b.key, announce = true)
            phrase = ""
            if (onboarding) finishOnboarding()
            nav.reset(Route.Day)
            return
        }
        if (thinking) return
        scope.launch {
            thinking = true
            val r = try {
                interpreter.interpret(
                    InterpretRequest(
                        phrase = phrase, today = today, selectedDay = day, timeZone = zone, locale = app.takt.domain.text.Lang.speechLocale,
                        defaultDurationMin = cal.settings.defaultDurationMin,
                        existing = cal.events.map { EventSummary(it.id, it.title, it.date, it.startMinute, it.durationMin, it.color) },
                        nowMinute = clock.minuteOfDay(),
                    ),
                )
            } finally {
                thinking = false
            }
            reviewSource = r.source
            interpreter.lastProblem?.let { toast.show(tr("{0} Разобрал по правилам.", it)) }
            when (r.action) {
                InterpretAction.None -> voiceError = r.clarifications.firstOrNull() ?: tr("Скажи или напиши, что нужно сделать.")
                InterpretAction.Replan -> {
                    val intent = r.replan ?: return@launch
                    proposeReplan(intent)
                }
                InterpretAction.Recolor -> {
                    val change = r.recolor ?: return@launch
                    val ids = change.candidateIds.toSet()
                    // Ordinary code checks the ids: only existing events can be recoloured.
                    val found = cal.events.filter { it.id in ids }
                    if (found.isEmpty()) { voiceError = tr("Не нашёл такое дело. Проверь название и дату."); return@launch }
                    review = ReviewState(recolor = found, recolorTo = change.color, chosen = found.singleOrNull()?.id)
                    reviewError = null
                    nav.push(Route.Review, "parse")
                }
                InterpretAction.Edit -> {
                    val change = r.edit ?: return@launch
                    val ids = change.candidateIds.toSet()
                    val found = cal.events.filter { it.id in ids }
                    if (found.isEmpty()) { voiceError = tr("Не нашёл такое дело. Проверь название и дату."); return@launch }
                    review = ReviewState(edit = change, editTargets = found, chosen = found.singleOrNull()?.id)
                    reviewError = null
                    nav.push(Route.Review, "parse")
                }
                InterpretAction.Create -> {
                    review = ReviewState(
                        items = proposeTimes(r.drafts.map { d ->
                            val who = app.takt.logic.People.mentioned(d.title, cal.people).map { it.id }
                            val est = app.takt.logic.Durations.estimate(
                                d.title, if (d.durationNamed) d.durationMin else null, cal.settings.defaultDurationMin,
                                cal.settings.durationRules, cal.events.filter { it.date < today }, cal.settings.learnDurations,
                            )
                            // «Вечером»: no clock time yet; the planner finds a free window inside the evening.
                            val e = TaktEvent(newId(), d.title, d.date, if (d.part != null) null else d.startMinute, est.minutes.coerceIn(1, 1440), zone, color = d.color, symbol = d.symbol,
                                people = who, fixed = isAgreed(d, who), optional = d.optional, important = d.important, deadline = d.deadline)
                            ReviewItem(
                                e.copy(note = deadlineNote(d)), d.durationNamed, e.title, Ru.numeric(e.date), e.startMinute?.let(Ru::time) ?: "", e.durationMin.toString(), d.repeat,
                                dayNamed = d.dayNamed, after = d.after, notAfter = d.deadlineMinute,
                                rank = if (d.important) -1 else if (d.optional) 1 else 0,
                                choices = d.timeChoices, part = d.part,
                                passed = d.repeat == null && d.part == null && app.takt.logic.Halves.passed(d.startMinute, d.date, today, clock.minuteOfDay()),
                                durationSource = est.source, durationLow = est.low, durationHigh = est.high,
                            )
                        }).also { items -> count { u -> u.copy(phrases = u.phrases + 1, timeQuestions = u.timeQuestions + items.count { it.choices.isNotEmpty() }) } },
                    )
                    reviewError = null
                    nav.push(Route.Review, "parse")
                }
            }
        }
    }

    /** A spoken change of the whole day: computed, shown, and applied only after «Применить». */
    private fun proposeReplan(intent: app.takt.domain.contracts.ReplanIntent) {
        val p = app.takt.logic.Replanner.propose(intent, cal.events, today, clock.minuteOfDay(), newId = ::newId, zone = zone)
        if (p.isEmpty) {
            voiceError = p.notes.firstOrNull() ?: tr("Менять нечего — день и так свободен.")
            return
        }
        review = ReviewState(replan = p)
        count { it.copy(replansShown = it.replansShown + 1) }
        reviewError = null
        nav.push(Route.Review, "parse")
    }

    /** Words of a time agreed with others: such an event is fixed and replanning never moves it. */
    private val agreed = Regex(
        """(?i)(встреч|созвон|звонок\s+с|совещ|планёрк|планерк|собрани|собеседован|интервью|при[её]м|врач|доктор|стоматолог|зубн|терапевт|окулист|парикмахер|маникюр|нотариус|поезд|рейс|самол[её]т|автобус|концерт|театр|кино|сеанс|урок|лекци|пара\b|экзамен|репетитор|зустріч|дзвінок\s+з|нарад|співбесід|прийом|лікар|перукар|потяг|літак|іспит|meeting|call\s+with|appointment|interview|doctor|dentist|flight|train|class\b|lecture|exam|haircut|standup|stand-up|sync\b|1:1|one-on-one)""",
    )

    private fun isAgreed(d: app.takt.domain.contracts.EventDraft, people: List<String>): Boolean =
        d.startMinute != null && d.part == null && (people.isNotEmpty() || agreed.containsMatchIn(d.title))

    /** The person picked one of the times an item could mean («6:30 или 18:30»). */
    fun pickTime(index: Int, minute: Int) {
        val rv = review
        val it = rv.items.getOrNull(index) ?: return
        review = rv.copy(items = rv.items.toMutableList().also { l ->
            l[index] = it.copy(event = it.event.copy(startMinute = minute), start = Ru.time(minute), choices = emptyList(), proposed = false, passed = false)
        })
        reviewError = null
    }

    /** «Сколько займёт?» on an item whose length cannot be guessed («на объект»): one tap sets it. */
    fun setReviewDuration(index: Int, minutes: Int) {
        val rv = review
        val it = rv.items.getOrNull(index) ?: return
        review = rv.copy(items = rv.items.toMutableList().also { l ->
            l[index] = it.copy(event = it.event.copy(durationMin = minutes), duration = minutes.toString(), durationNamed = true, durationSource = app.takt.logic.Durations.Source.Said)
        })
        rememberDuration(it.title, minutes)
        reviewError = null
    }

    private fun reviewItemDurationChanged(title: String, before: Int, after: Int) {
        if (before != after) rememberDuration(title, after)
    }

    /** With «Запоминать длительность» on, a length set by hand becomes the person's rule for that task. */
    private fun rememberDuration(title: String, minutes: Int) {
        if (!cal.settings.learnDurations || title.isBlank()) return
        val key = "name:" + app.takt.logic.Durations.nameKey(title)
        scope.launch { repo.update { c -> c.copy(settings = c.settings.copy(durationRules = (c.settings.durationRules + (key to minutes)).entries.toList().takeLast(200).associate { it.key to it.value })) } }
    }

    /** «Завтра в 09:30»: the said time, a day later. */
    fun pickTomorrow(index: Int) {
        val rv = review
        val it = rv.items.getOrNull(index) ?: return
        val minute = it.event.startMinute ?: return
        val date = Days.shift(it.event.date, 1)
        review = rv.copy(items = rv.items.toMutableList().also { l ->
            l[index] = it.copy(event = it.event.copy(date = date, startMinute = minute), date = Ru.numeric(date), start = Ru.time(minute), choices = emptyList(), proposed = false, passed = false)
        })
        reviewError = null
    }

    /** «до пятницы», «до 18:00», «если будет время»: kept in the note so no part of the phrase is lost. */
    private fun deadlineNote(d: app.takt.domain.contracts.EventDraft): String = listOfNotNull(
        // «до 25 декабря»: a date reads right after «до» in every language (a weekday name would need its own case).
        d.deadline?.let { tr("Срок — до {0}", Ru.dayMonth(it)) },
        d.deadlineMinute?.takeIf { d.deadline == null }?.let { tr("Срок — до {0}", Ru.time(it)) },
        if (d.important) tr("Срочно") else null,
        if (d.optional) tr("Если будет время") else null,
        d.condition?.let { tr("Условие: {0}", it.replaceFirstChar { ch -> ch.lowercase() }) },
    ).joinToString(" · ")

    /** Which on-device model parsed the last phrase (shown on the review screen), or null for the rules. */
    var reviewSource by mutableStateOf<String?>(null)
        private set

    fun updateCloud(f: (app.takt.domain.model.CloudAi) -> app.takt.domain.model.CloudAi) {
        val store = services.secrets
        if (store == null) {
            scope.launch { repo.update { it.copy(settings = it.settings.copy(cloud = f(it.settings.cloud))) } }
            return
        }
        val next = f(cloud())
        if (next.key != secretKey) { store.write(CLOUD_KEY, next.key.ifBlank { null }); secretKey = next.key }
        scope.launch { repo.update { it.copy(settings = it.settings.copy(cloud = next.copy(key = ""))) } }
    }

    var cloudChecking by mutableStateOf(false)
        private set
    var cloudStatus by mutableStateOf<String?>(null)

    /** Sends one sample phrase to the cloud model and says whether the key and the model work. */
    fun checkCloud() {
        if (cloudChecking) return
        val model = app.takt.logic.CloudModel(cloud().copy(enabled = true), services.http)
        (model.availability() as? Availability.Unavailable)?.let { cloudStatus = it.reason; return }
        cloudChecking = true
        cloudStatus = null
        scope.launch {
            val req = InterpretRequest(tr("В понедельник вечером бассейн"), today = today, selectedDay = day, timeZone = zone, defaultDurationMin = cal.settings.defaultDurationMin)
            val started = clock.now()
            cloudStatus = try {
                val json = model.answer(app.takt.logic.ModelPrompt.instructions(req), req.phrase)
                val r = app.takt.logic.ModelPrompt.decode(json, req)
                val sec = ((clock.now() - started).inWholeMilliseconds / 100) / 10.0
                if (r == null || r.drafts.isEmpty()) tr("Сервис ответил, но модель ошиблась в формате. Попробуй другую модель.")
                else tr("Работает: «{0}», {1}", r.drafts.first().title, Ru.dayMonth(r.drafts.first().date)) + (r.drafts.first().startMinute?.let { tr(" в ") + Ru.time(it) } ?: "") + tr(" · {0} с", sec)
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                e.message ?: tr("Не получилось.")
            } finally {
                cloudChecking = false
            }
        }
    }

    /** One line for the profile row. */
    fun smartSummary(s: app.takt.domain.model.UserSettings): String = when {
        !s.smartParsing -> tr("Выключен")
        services.localModel?.availability() is Availability.Available -> services.localModel.name + tr(" на телефоне")
        phoneAiState is app.takt.domain.contracts.PhoneAiState.Ready -> services.phoneAi!!.name + tr(" на телефоне")
        cloud(s).let { it.enabled && it.key.isNotBlank() } -> app.takt.logic.CloudProvider.of(s.cloud.provider).label + tr(" в облаке")
        // The switch is on but there is nothing to ask yet: say that, not «Только правила» next to a switch that is on.
        else -> tr("Включён, модель не подключена")
    }

    fun setSmartParsing(on: Boolean) {
        scope.launch { repo.update { it.copy(settings = it.settings.copy(smartParsing = on)) } }
    }

    fun updateReviewItem(i: Int, f: (ReviewItem) -> ReviewItem) {
        review = review.copy(items = review.items.mapIndexed { j, it -> if (j == i) f(it).let { n -> if (n.start != it.start) n.copy(proposed = false) else n } else it })
        reviewError = null
    }

    fun removeReviewItem(i: Int) {
        review = review.copy(items = review.items.filterIndexed { j, _ -> j != i })
        count { it.copy(corrections = it.corrections + 1) }
    }

    /**
     * Private usage numbers (see [app.takt.domain.model.Usage]): counted on this device only, and only while the
     * person leaves «Считать на устройстве» on. Never the words, only how many.
     */
    private fun count(f: (app.takt.domain.model.Usage) -> app.takt.domain.model.Usage) {
        if (!cal.settings.countUsage || repo.state.value != app.takt.data.LoadState.Ready) return
        scope.launch { repo.update { c -> if (!c.settings.countUsage) c else c.copy(settings = c.settings.copy(usage = f(c.settings.usage))) } }
    }

    fun setCountUsage(on: Boolean) {
        scope.launch { repo.update { c -> c.copy(settings = c.settings.copy(countUsage = on, usage = if (on) c.settings.usage else app.takt.domain.model.Usage())) } }
    }

    /** Saves the checked plan: said times stay as said, proposed ones as shown («Сохранить план»). */
    fun acceptReview() {
        val rv = review
        rv.replan?.let { p ->
            scope.launch {
                val snap = repo.update { c -> c.copy(events = p.applyTo(c.events)) }
                count { it.copy(replansApplied = it.replansApplied + 1) }
                phrase = ""
                consumedReview = rv
                planDraft = PlanDraft(at = clock.now().epochSeconds)
                nav.reset(Route.Day)
                sound(app.takt.platform.Sound.Added)
                toast.show(tr("День перестроен")) { scope.launch { repo.restore(snap) } }
            }
            return
        }
        // «В половине седьмого»: saving waits until the person says morning or evening.
        if (rv.items.any { it.passed }) {
            reviewError = tr("Время уже прошло — выбери, когда сделать.")
            return
        }
        if (rv.items.any { it.choices.isNotEmpty() }) {
            reviewError = tr("Выбери время: утро или вечер.")
            return
        }
        if (rv.isEdit) {
            val change = rv.edit ?: return
            val id = rv.chosen ?: return run { reviewError = tr("Выбери одно дело.") }
            val e = byId(id) ?: return run { reviewError = tr("Не нашёл такое дело. Проверь название и дату.") }
            val after = app.takt.logic.EditApply.apply(e, change)
            phrase = ""
            if (after == null) { delete(id); return }
            Conflicts.invalid(after)?.let { m -> reviewError = m; return }
            scope.launch {
                val snap = repo.update { c -> c.copy(events = c.events.map { if (it.id == id) after else it }) }
                day = after.date
                nav.reset(Route.Day)
                if (change.kind == app.takt.domain.contracts.EditKind.Done) sound(app.takt.platform.Sound.Done) else sound(app.takt.platform.Sound.Added)
                toast.show(tr("Изменено")) { scope.launch { repo.restore(snap) } }
            }
            return
        }
        if (rv.isRecolor) {
            val id = rv.chosen ?: return run { reviewError = tr("Выбери одно дело.") }
            scope.launch {
                repo.update { c -> c.copy(events = c.events.map { if (it.id == id) it.copy(color = rv.recolorTo) else it }) }
                byId(id)?.let { day = it.date }
                phrase = ""
                nav.reset(Route.Day)
            }
            return
        }
        val events = mutableListOf<TaktEvent>()
        val repeats = mutableMapOf<String, app.takt.domain.model.Repeat>()
        for ((i, it) in rv.items.withIndex()) {
            val n = i + 1
            val date = Ru.parseDate(it.date, today.year) ?: return run { reviewError = tr("Дело {0}: выбери дату в формате ДД.ММ.ГГГГ.", n) }
            val start = if (it.start.isBlank()) null else Ru.parseTime(it.start) ?: return run { reviewError = tr("Дело {0}: время в формате ЧЧ:ММ.", n) }
            val dur = it.duration.trim().toIntOrNull() ?: return run { reviewError = tr("Дело {0}: длительность от 1 до 1440 минут.", n) }
            val e = it.event.copy(title = it.title.trim(), date = date, startMinute = start, durationMin = dur)
            Conflicts.invalid(e)?.let { m -> reviewError = tr("Дело {0}: {1}", n, m); return }
            events += e
            it.repeat?.let { r -> repeats[e.id] = r }
        }
        if (events.isEmpty()) { reviewError = tr("Нет дел для добавления."); return }
        scope.launch {
            val pairs = Conflicts.pairs(events, cal.events)
            if (pairs.isNotEmpty()) {
                // «Найти свободное время» moves only the new tasks that overlap; what is already in the calendar stays.
                val moved = mutableListOf<TaktEvent>()
                for (x in events) {
                    if (pairs.none { it.first.id == x.id }) continue
                    val busy = cal.events + events.filter { it.id != x.id }.map { y -> moved.firstOrNull { it.id == y.id } ?: y }
                    Conflicts.freeSlot(x, busy, nowMinute = if (x.date == today) clock.minuteOfDay() else null)?.let { moved += x.copy(startMinute = it) }
                }
                val all = moved.size == pairs.map { it.first.id }.distinct().size
                val answer = if (all) alert.choose(if (pairs.size > 1) tr("Время занято") else tr("Это время занято"), Conflicts.describe(pairs), tr("Найти свободное время"), tr("Сохранить как есть"), tr("Отмена"))
                    else if (alert.confirm(if (pairs.size > 1) tr("Время занято") else tr("Это время занято"), Conflicts.describe(pairs) + " " + tr("В этот день нет свободного окна такой длины."), tr("Сохранить как есть"), tr("Отмена"))) 1 else null
                when (answer) {
                    0 -> {
                        val byId = moved.associateBy { it.id }
                        val fixed = events.map { byId[it.id] ?: it }
                        events.clear(); events += fixed
                        toast.show(tr("Нашёл время: {0}", moved.joinToString(", ") { "«${it.title}» ${Ru.time(it.startMinute!!)}" }))
                    }
                    1 -> {}
                    else -> return@launch
                }
            }
            val used = events.flatMap { it.people }.toSet()
            repo.update { c ->
                // A restored draft saved twice (a crash between saving and clearing it, a double tap) adds nothing new.
                val fresh = events.filter { e -> c.events.none { it.id == e.id } }
                if (fresh.isEmpty()) return@update c
                var next = c.copy(events = c.events + fresh, people = c.people + rv.newPeople.filter { it.id in used && c.people.none { p -> p.id == it.id } })
                for (e in fresh) repeats[e.id]?.let { r -> next = Recurrence.start(next, e, r, today, ::newId) }
                next
            }
            sound(app.takt.platform.Sound.Added)
            day = events.first().date
            phrase = ""
            consumedReview = rv
            planDraft = PlanDraft(at = clock.now().epochSeconds)
            val now = clock.now().epochSeconds
            count { UsageLog.planSaved(it, now).let { u -> if (onboarding && u.onboarding.isEmpty()) u.copy(onboarding = "plan") else u } }
            val first = onboarding
            if (onboarding) finishOnboarding()
            nav.reset(Route.Day)
            if (first) toast.show(tr("Твой день сохранён"))
            // Reminders are asked for after the first plan, when they make sense.
            if (events.any { it.startMinute != null }) offerReminders()
        }
    }

    /**
     * The plan before it is saved: tasks said without a time get a free window of their day with the same
     * planner as «Спланировать день» (9:00–21:00, 10 minutes apart; today from now). Said times are never
     * moved. Repeating tasks, past days and what does not fit keep no time.
     */
    private suspend fun proposeTimes(items: List<ReviewItem>): List<ReviewItem> {
        val loose = items.filter { it.start.isBlank() && it.repeat == null && it.event.date >= today }
        if (loose.isEmpty()) return items
        val defaults = PlanState()
        val from = Ru.parseTime(defaults.from) ?: 540
        val to = Ru.parseTime(defaults.to) ?: 1260
        val gap = defaults.gap.toIntOrNull() ?: 10
        val placed = mutableMapOf<String, Int>()
        for ((date, list) in loose.groupBy { it.event.date }) {
            // Busy: the calendar of that day and the times said in this same phrase.
            val fixed = cal.events.filter { it.date == date && it.startMinute != null } +
                items.filter { it.event.date == date && it.start.isNotBlank() }.mapNotNull { r -> Ru.parseTime(r.start)?.let { r.event.copy(startMinute = it) } } +
                foreignBusy(date)
            // «срочно» first, «если будет время» last; «после него» right after the task said before it.
            val ordered = list.sortedBy { it.rank }
            val follows = items.zipWithNext().filter { (_, b) -> b.after && b.event.date == date }.associate { (a, b) -> b.event.id to a.event.id }
            val notAfter = list.mapNotNull { i -> i.notAfter?.let { i.event.id to it } }.toMap()
            val r = services.planner.propose(
                PlanRequest(
                    date, fixed, ordered.map { it.event }, from, to, gap, false, nowMinute = if (date == today) clock.minuteOfDay() else null, spread = true,
                    follows = follows, notAfter = notAfter,
                    // «срочно»: the first free window, not a spread one.
                    notBefore = list.filter { it.rank < 0 }.associate { it.event.id to from - gap } +
                        list.mapNotNull { i -> i.part?.let { i.event.id to it.from - gap } },
                ).let { req -> req.copy(notAfter = req.notAfter + list.mapNotNull { i -> i.part?.let { p -> i.event.id to minOf(p.to, maxOf(to, p.from + i.event.durationMin)) } }) },
            )
            r.placed.forEach { placed[it.eventId] = it.startMinute }
        }
        // Late in the evening today is full: tasks said without a day go to tomorrow's free windows.
        val tomorrow = Days.shift(today, 1)
        val late = loose.filter { it.event.id !in placed && !it.dayNamed && it.event.date == today }
        val moved = mutableMapOf<String, Int>()
        if (late.isNotEmpty()) {
            val fixed = cal.events.filter { it.date == tomorrow && it.startMinute != null } + foreignBusy(tomorrow) +
                items.filter { it.event.date == tomorrow && it.start.isNotBlank() }.mapNotNull { r -> Ru.parseTime(r.start)?.let { r.event.copy(startMinute = it) } } +
                loose.filter { it.event.date == tomorrow && it.event.id in placed }.map { it.event.copy(startMinute = placed[it.event.id]) }
            val r = services.planner.propose(PlanRequest(tomorrow, fixed, late.map { it.event.copy(date = tomorrow) }, from, to, gap, false, nowMinute = null, spread = true))
            r.placed.forEach { moved[it.eventId] = it.startMinute }
        }
        return items.map { r ->
            placed[r.event.id]?.let { r.copy(start = Ru.time(it), proposed = true) }
                ?: moved[r.event.id]?.let { r.copy(event = r.event.copy(date = tomorrow), date = Ru.numeric(tomorrow), start = Ru.time(it), proposed = true, movedToTomorrow = true) }
                ?: r
        }
    }

    /** «Оставить без времени»: drops the proposed times, the tasks wait in «Без времени». */
    fun keepUntimed() {
        review = review.copy(items = review.items.map {
            when {
                // Back to the day that was meant: without a time it waits there.
                it.movedToTomorrow -> it.copy(start = "", proposed = false, movedToTomorrow = false, event = it.event.copy(date = today), date = Ru.numeric(today))
                it.proposed -> it.copy(start = "", proposed = false)
                else -> it
            }
        })
    }

    // ---------- photo note ----------

    var photo by mutableStateOf<Photo?>(null)
    var ocrBusy by mutableStateOf(false)
    var ocrProgress by mutableStateOf<String?>(null)
    var ocrFailed by mutableStateOf(false)
    var scanError by mutableStateOf<String?>(null)
    var paperText by mutableStateOf("")
    var oneNote by mutableStateOf(false)
    private var ocrJob: Job? = null

    fun openScan() {
        ocrJob?.cancel()
        photo = null; ocrBusy = false; ocrProgress = null; ocrFailed = false; scanError = null; paperText = ""; oneNote = false
        fromAdd(Route.Scan)
    }

    fun pickPhoto() {
        scope.launch {
            val f = runCatching { services.files.pick(PickKind.Photo, multiple = false) }.getOrNull()?.firstOrNull() ?: return@launch
            if (!f.mime.startsWith("image/") || f.size > 24_000_000) { scanError = tr("Выбери снимок до 24 МБ."); return@launch }
            val bmp = decodeImage(f.bytes) ?: return@launch run { scanError = tr("Не получилось открыть снимок. Выбери другой.") }
            ocrJob?.cancel(); ocrBusy = false
            photo = Photo(f.bytes, f.mime, bmp)
            scanError = null; ocrProgress = null
        }
    }

    fun recognize() {
        val p = photo ?: return
        if (ocrBusy) return
        ocrBusy = true; ocrFailed = false; ocrProgress = tr("Готовлю распознавание…")
        ocrJob = scope.launch {
            var text = ""
            try {
                services.ocr.recognize(p.bytes, p.mime).collect { ev ->
                    when (ev) {
                        is OcrEvent.Progress -> ocrProgress = ev.label
                        is OcrEvent.Done -> text = ev.text.trim()
                        is OcrEvent.Failed -> { ocrFailed = true; scanError = ev.message }
                    }
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                ocrFailed = true
            }
            if (photo !== p) return@launch
            ocrBusy = false
            if (text.isEmpty()) ocrFailed = true
            paperText = text
            nav.push(Route.PaperText, "ocr")
        }
    }

    fun savePaper() {
        val parts = PaperText.parts(paperText, oneNote)
        if (parts.isEmpty()) return
        val dur = cal.settings.defaultDurationMin
        val add = parts.map { p ->
            val (title, note) = PaperText.titleAndNote(p)
            TaktEvent(newId(), title, day, null, dur, zone, note = note, symbol = app.takt.logic.CommandParser.guessSymbol(title))
        }
        scope.launch {
            repo.update { it.copy(events = it.events + add) }
            sound(app.takt.platform.Sound.Added)
            nav.reset(Route.Day)
        }
    }

    // ---------- planner ----------

    var plan by mutableStateOf(PlanState())
    var planError by mutableStateOf<String?>(null)

    fun openPlan(from: String) {
        plan = PlanState(tasks = eventsOn(day).filter { it.startMinute == null && !it.done }.map { it.id }.toSet())
        planError = null
        nav.push(Route.Plan, from)
    }

    fun suggest() {
        val p = plan
        val a = Ru.parseTime(p.from)
        val b = Ru.parseTime(p.to).let { if (p.to.trim() == "24:00") 1440 else it }
        val gap = p.gap.trim().toIntOrNull()
        if (a == null || b == null || a >= b || gap == null || gap !in 0..180) { planError = tr("Проверь границы дня и перерыв от 0 до 180 минут."); return }
        val list = eventsOn(day)
        val tasks = list.filter { it.id in p.tasks && it.startMinute == null }
        val r = services.planner.propose(
            PlanRequest(day, list.filter { it.startMinute != null }, tasks, a, b, gap, p.late, nowMinute = if (day == today) clock.minuteOfDay() else null, spread = true),
        )
        plan = p.copy(
            proposal = r.placed.mapNotNull { s -> tasks.firstOrNull { it.id == s.eventId }?.let { ProposalItem(it, s.startMinute, s.reason) } },
            unplaced = r.unplaced.mapNotNull { id -> tasks.firstOrNull { it.id == id } },
            explanation = r.explanation,
        )
        planError = null
        nav.push(Route.Proposal, "suggest")
    }

    fun applyPlan() {
        val accepted = plan.proposal.filter { it.checked }
        if (accepted.isEmpty()) return
        val moved = accepted.map { it.event.copy(startMinute = it.start) }
        // Check again: the calendar may have changed since the proposal.
        val others = cal.events.filter { e -> moved.none { it.id == e.id } }
        if (moved.any { Conflicts.overlap(it, others + moved) != null } || moved.any { byId(it.id)?.startMinute != null }) {
            planError = tr("План устарел. Вернись к выбору времени."); return
        }
        scope.launch {
            val snap = repo.update { c -> c.copy(events = c.events.map { e -> moved.firstOrNull { it.id == e.id }?.let { e.copy(startMinute = it.startMinute) } ?: e }) }
            nav.reset(Route.Day)
            toast.show(tr("План обновлён")) { scope.launch { repo.restore(snap) } }
        }
    }

    // ---------- backgrounds ----------

    var themeError by mutableStateOf<String?>(null)

    fun openTheme(from: String) {
        themeError = null
        nav.push(Route.Theme, from)
    }

    fun setBackground(key: String, announce: Boolean = false) {
        if (cal.settings.background == key) return
        scope.launch {
            val snap = repo.update { it.copy(settings = it.settings.copy(background = key)) }
            if (announce) {
                val label = app.takt.ui.theme.Backdrop.fromKey(key)?.label ?: tr("Своё фото")
                toast.show(tr("Фон: {0}", label)) { scope.launch { repo.restore(snap) } }
            }
        }
    }

    fun pickBackgroundPhoto() {
        scope.launch {
            val f = runCatching { services.files.pick(PickKind.Photo, multiple = false) }.getOrNull()?.firstOrNull() ?: return@launch
            if (f.mime !in setOf("image/png", "image/jpeg", "image/webp") || f.size > 24L * 1024 * 1024) {
                themeError = tr("Выбери фото PNG, JPEG или WebP до 24 МБ."); return@launch
            }
            val bmp = decodeImage(f.bytes) ?: return@launch run { themeError = tr("Не получилось открыть фото. Выбери другое.") }
            val id = newId()
            runCatching { repo.blobs.put(id, f.bytes) }.onFailure { themeError = tr("Не хватает места для фото."); return@launch }
            images.put(id, bmp)
            themeError = null
            setBackground("img:$id")
        }
    }

    // ---------- stats ----------

    var period by mutableStateOf(Stats.Period.Week)

    // ---------- profile ----------

    fun setName(name: String) {
        val n = name.trim().take(30)
        scope.launch { repo.update { it.copy(settings = it.settings.copy(name = n)) } }
    }

    fun setDefaultDuration(text: String): Boolean {
        val v = text.trim().toIntOrNull()
        if (v == null || v !in 1..720) return false
        scope.launch { repo.update { it.copy(settings = it.settings.copy(defaultDurationMin = v)) } }
        return true
    }

    // ---------- transfer ----------

    var exportFrom by mutableStateOf("")
    var exportTo by mutableStateOf("")
    var importPreview by mutableStateOf<ImportPreview?>(null)
    var importNote by mutableStateOf("")
    var transferError by mutableStateOf<String?>(null)
    private var importRequest = 0

    fun openTransfer(from: String) {
        val days = cal.events.map { it.date }.sorted()
        exportFrom = Ru.numeric(days.firstOrNull() ?: today)
        exportTo = Ru.numeric(days.lastOrNull() ?: today)
        importPreview = null; importNote = ""; transferError = null
        nav.push(Route.Transfer, from)
    }

    /** Timed events in the export range, or null with a message when the dates are wrong. */
    fun exportRange(): Pair<List<TaktEvent>?, String> {
        val a = Ru.parseDate(exportFrom, today.year)
        val b = Ru.parseDate(exportTo, today.year)
        if (a == null || b == null || a > b) return null to tr("Проверь даты.")
        val items = cal.events.filter { it.date in a..b && it.startMinute != null }.sortedWith(compareBy({ it.date }, { it.startMinute }))
        return items to if (items.isEmpty()) tr("В этом диапазоне нет дел со временем.") else Ru.plural(items.size) + tr(" со временем")
    }

    fun export() {
        val items = exportRange().first ?: return
        if (items.isEmpty()) return
        val text = Ics.encode(items, zone, clock.now())
        val name = "Takt-${items.first().date}-${items.last().date}.ics"
        scope.launch {
            val ok = runCatching { services.files.save(name, "text/calendar", text.encodeToByteArray()) }.getOrDefault(false)
            if (ok) toast.show(tr("Файл сохранён: {0}", Ru.plural(items.size, Ru.EVENTS)))
        }
    }

    fun pickIcs() {
        val request = ++importRequest
        importPreview = null; importNote = ""; transferError = null
        scope.launch {
            val f = runCatching { services.files.pick(PickKind.Calendar, multiple = false) }.getOrNull()?.firstOrNull() ?: return@launch
            if (request != importRequest) return@launch
            if (f.size > Ics.MAX_BYTES) { transferError = tr("Выбери файл .ics до 5 МБ."); return@launch }
            val r = Ics.decode(f.bytes.decodeToString(), cal.events, zone, cal.settings.defaultDurationMin, ::newId, requireCalendar = true)
            if (request != importRequest) return@launch
            if (r == null) { transferError = tr("Файл не похож на календарь .ics."); return@launch }
            importPreview = ImportPreview(r.events, r.duplicates, r.skipped)
            importNote = tr("Подходит — {0}. Повторов — {1}. Пропущено — {2}.", r.events.size, r.duplicates, r.skipped)
        }
    }

    fun acceptImport() {
        val p = importPreview ?: return
        if (p.events.isEmpty()) return
        scope.launch {
            val snap = repo.update { it.copy(events = it.events + p.events) }
            sound(app.takt.platform.Sound.Added)
            day = p.events.minOf { it.date }
            importPreview = null
            nav.reset(Route.Day)
            toast.show(tr("Добавлено: {0}", Ru.plural(p.events.size, Ru.EVENTS))) { scope.launch { repo.restore(snap) } }
        }
    }

    // ---------- backup ----------

    var backupPreview by mutableStateOf<BackupPreview?>(null)
    var backupError by mutableStateOf<String?>(null)
    var backupBusy by mutableStateOf(false)

    /** The whole calendar with its files in one file, saved where the person chooses. */
    fun saveBackup() {
        if (backupBusy) return
        backupBusy = true; backupError = null
        scope.launch {
            try {
                val data = repo.data.value
                val files = app.takt.logic.CloudMerge.blobs(data).mapNotNull { id -> repo.blobs.get(id)?.let { id to it } }.toMap()
                val now = clock.now().toLocalDateTime(clock.timeZone())
                val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { app.takt.logic.Backup.encode(data, files, now.toString()) }
                val ok = runCatching { services.files.save("Takt-${now.date}.json", "application/json", text.encodeToByteArray()) }.getOrDefault(false)
                if (ok) toast.show(tr("Копия сохранена"))
            } finally { backupBusy = false }
        }
    }

    fun pickBackup() {
        backupPreview = null; backupError = null
        scope.launch {
            val f = runCatching { services.files.pick(PickKind.Backup, multiple = false) }.getOrNull()?.firstOrNull() ?: return@launch
            if (f.size > app.takt.logic.Backup.MAX_BYTES) { backupError = tr("Файл слишком большой."); return@launch }
            backupBusy = true
            try {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching { app.takt.logic.Backup.decode(f.bytes.decodeToString(), ::newId) }
                }
                r.onFailure { backupError = tr(it.message ?: "Файл повреждён") }
                r.onSuccess { b ->
                    val d = b.data
                    var text = tr("В копии: {0}, страниц дневника — {1}, людей — {2}, встреч — {3}.", Ru.plural(d.events.size, Ru.TASKS), d.pages.size, d.people.size, d.meetings.size)
                    if (b.missingFiles > 0) text += " " + tr("Без файлов: {0}.", b.missingFiles)
                    backupPreview = BackupPreview(b, text)
                }
            } finally { backupBusy = false }
        }
    }

    /** Replaces the calendar with the backup; the toast undoes it. */
    fun acceptBackup() {
        val p = backupPreview ?: return
        scope.launch {
            p.restored.files.forEach { (id, bytes) -> repo.blobs.put(id, bytes) }
            val snap = repo.update { app.takt.logic.Backup.applyTo(it, p.restored.data) }
            backupPreview = null
            nav.reset(Route.Day)
            toast.show(tr("Данные восстановлены из копии")) { scope.launch { repo.restore(snap) } }
        }
    }

    // ---------- back ----------

    fun back() {
        when (nav.current) {
            Route.Voice -> stopListening()
            Route.Edit -> {
                // Closing a changed task asks; a plan item or a new empty task just closes (the plan keeps its draft).
                val d = draft
                if (d != null && reviewEdit == null && editorDirty(d)) {
                    scope.launch {
                        when (alert.choose(tr("Изменения не сохранены"), tr("Сохранить «{0}»?", d.title.ifBlank { tr("Новое дело") }), tr("Сохранить"), tr("Не сохранять"), tr("Продолжить правку"))) {
                            0 -> saveDraft()
                            1 -> { planDraft = planDraft.copy(editor = null, editorItem = null); draft = null; nav.pop() }
                            else -> {}
                        }
                    }
                    return
                }
            }
            else -> {}
        }
        nav.pop()
    }

    // ---------- drafts ----------

    /** The unsaved plan and edit, kept on the device (see [PlanDraft]). */
    var planDraft by mutableStateOf(PlanDraft())
        private set
    private var draftLoaded = false
    private var draftTracking = false

    private class DraftInputs(val route: Route, val phrase: String, val typed: Boolean, val review: ReviewState, val editor: EditorDraft?, val item: Int?)

    private fun trackDrafts() {
        scope.launch {
            androidx.compose.runtime.snapshotFlow { DraftInputs(nav.current, phrase, typeFirst, review, draft, reviewEdit) }.collect { follow(it) }
        }
        // Written a moment after the last change; removed when there is nothing left.
        scope.launch {
            androidx.compose.runtime.snapshotFlow { planDraft }.distinctUntilChanged().collectLatest { d ->
                if (!draftLoaded) return@collectLatest
                kotlinx.coroutines.delay(250)
                runCatching { if (d.isEmpty) repo.blobs.delete(PlanDraft.BLOB) else repo.blobs.put(PlanDraft.BLOB, d.encode()) }
            }
        }
    }

    private var lastPhrase = ""
    /** The plan just saved: the review screen still shows it for a moment, and it must not come back as a draft. */
    private var consumedReview: ReviewState? = null

    private fun follow(i: DraftInputs) {
        if (!draftLoaded) return
        var d = planDraft
        // The phrase was used up (a move, a deletion, a rebuilt day, a saved plan): it is no longer an unfinished plan.
        // Only a change from said to empty counts, so a draft restored at start keeps its phrase.
        if (lastPhrase.isNotBlank() && i.phrase.isBlank() && d.items.isEmpty() && d.editor == null) d = d.copy(phrase = "")
        lastPhrase = i.phrase
        when (i.route) {
            Route.Voice -> if (i.phrase.isNotBlank()) d = d.copy(phrase = i.phrase, typed = i.typed)
            Route.Review -> {
                val rv = i.review
                if (rv.items.isNotEmpty() && !rv.isReplan && !rv.isEdit && !rv.isRecolor && rv !== consumedReview) {
                    d = d.copy(phrase = i.phrase.ifBlank { d.phrase }, items = rv.items)
                    // Back from the editor of a plan item: the change is in the items now.
                    if (d.editorItem != null) d = d.copy(editor = null, editorItem = null)
                }
            }
            Route.Edit -> i.editor?.let { e -> if (i.item != null || editorDirty(e)) d = d.copy(editor = e, editorItem = i.item) }
            else -> {}
        }
        if (d != planDraft) planDraft = d.copy(at = clock.now().epochSeconds)
    }

    private fun editorDirty(d: EditorDraft): Boolean =
        if (d.isNew) d.title.isNotBlank() || d.note.isNotBlank() || d.event.attachments.isNotEmpty()
        else byId(d.event.id)?.let { draftOf(it, isNew = false) != d } ?: true

    fun draftSummary(d: PlanDraft): String = listOfNotNull(
        // «Принять лекарство ×2» rather than the same name twice.
        d.items.takeIf { it.isNotEmpty() }?.let { items ->
            val names = items.groupingBy { it.title.ifBlank { tr("Дело") } }.eachCount().entries.map { (t, n) -> if (n > 1) "$t ×$n" else t }
            Ru.plural(items.size, Ru.TASKS) + ": " + names.take(3).joinToString(", ") + if (names.size > 3) "…" else ""
        },
        d.editor?.takeIf { d.editorItem == null }?.let { tr("Правка: «{0}»", it.title.ifBlank { tr("Новое дело") }) },
        d.phrase.takeIf { d.items.isEmpty() && d.editor == null && it.isNotBlank() }?.let { "«" + it.take(80) + "»" },
    ).joinToString("\n")

    /** «Продолжить»: back to where the person stopped, with everything they had. */
    fun continueDraft() {
        val d = planDraft
        // Before the first plan is saved the draft belongs to the first run («3 из 3», «Сохранить мой день»).
        if (!cal.settings.started) onboarding = true
        val root = if (cal.settings.started) Route.Day else Route.Start
        phrase = d.phrase
        typeFirst = d.typed
        reviewError = null
        editorError = null
        when {
            d.items.isNotEmpty() -> {
                review = ReviewState(items = d.items)
                nav.reset(root)
                nav.push(Route.Review, "draft")
                if (d.editor != null && d.editorItem != null && d.editorItem in d.items.indices) {
                    draft = d.editor; reviewEdit = d.editorItem
                    nav.push(Route.Edit, "review${d.editorItem}")
                }
            }
            d.editor != null -> {
                draft = d.editor; reviewEdit = null
                nav.reset(root)
                nav.push(Route.Edit, "draft")
            }
            else -> { nav.reset(root); nav.push(Route.Voice, "draft") }
        }
    }

    /** «Начать заново» on the card: asks first when there is work to lose. */
    fun discardDraft() {
        scope.launch {
            val d = planDraft
            if (d.hasWork && !alert.confirm(tr("Удалить незавершённый план?"), draftSummary(d), tr("Удалить"), tr("Отмена"))) return@launch
            planDraft = PlanDraft(at = clock.now().epochSeconds)
            phrase = ""
        }
    }
}
