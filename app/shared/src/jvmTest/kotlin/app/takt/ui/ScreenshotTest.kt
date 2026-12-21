package app.takt.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.takt.Appearance
import app.takt.Fixtures
import app.takt.TaktApp
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import app.takt.platform.PlatformServices
import app.takt.ui.nav.Route
import app.takt.ui.screens.AppModel
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Renders the real screens with the demo day at the reference moment (18.12.2026, Europe/Berlin) into
 * `shared/build/screenshots`. Each screen must render and must not be blank; the PNGs are compared by eye with
 * `prototype/` (see app/AGENTS_LOG.md).
 */
class ScreenshotTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    private fun shoot(
        name: String,
        width: Int = 390,
        height: Int = 844,
        dark: Boolean = false,
        fontScale: Float = 1f,
        highContrast: Boolean = false,
        demo: Boolean = true,
        document: String? = null,
        phone: Boolean = false,
        /** The phone's language: with the setting «auto» it picks the interface and the demo day's language. */
        system: String = "ru",
        /** The time on the phone. */
        at: Pair<Int, Int> = 8 to 0,
        setup: (AppModel) -> Unit = {},
    ) {
        val services = PlatformServices(
            PlatformStorage(MemoryDocumentStore(document), MemoryBlobStore(), "Данные хранятся только на этом устройстве, в памяти приложения."),
            clock = Fixtures.clock(at.first, at.second),
            // A phone-like set of services for the screens that exist only there.
            sound = if (phone) app.takt.platform.SoundPlayer { _, _ -> } else null,
            reminders = if (phone) PhoneReminders else null,
            lock = if (phone) PhoneLock else null,
            systemCalendar = if (phone) PhoneCalendar else null,
            store = if (phone) PhoneStore else null,
            meeting = if (phone) FakeMeeting() else null,
            player = if (phone) FakePlayer() else null,
            phoneAi = if (phone) FakePhoneAi() else null,
            hasShortcuts = phone,
            systemLanguage = system,
        )
        var model: AppModel? = null
        ImageComposeScene(width * 2, height * 2, Density(2f, fontScale)) {
            TaktApp(services, demo = demo, appearance = Appearance(dark = dark, highContrast = highContrast, reduceMotion = true)) { model = it }
        }.use { scene ->
            var t = 0L
            fun frames(n: Int) = repeat(n) { scene.render(t); t += 50_000_000L; Thread.sleep(5) }
            frames(10)
            model?.let(setup)
            frames(16)
            val img = scene.render(t)
            val bytes = img.encodeToData(EncodedImageFormat.PNG)!!.bytes
            File(out, "$name.png").writeBytes(bytes)
            assertTrue(bytes.size > 4000, "$name rendered blank")
            if (!name.startsWith("00-")) assertTrue(model?.repo?.state?.value == app.takt.data.LoadState.Ready, "$name stayed on the splash")
        }
    }

    private fun AppModel.firstId(title: String) = data.value.events.first { it.title == title }.id

    /** The key screens in both themes, side by side for the light/dark comparison (`tools` glue them into sheets). */
    private val pairs: List<Triple<String, Boolean, (AppModel) -> Unit>> = listOf(
        Triple("start", false) { m -> },
        Triple("day", true) { m -> },
        Triple("plan", false) { m -> m.start(typed = true); m.phrase = "Завтра стоматолог в 10, купить хлеб и позвонить маме"; m.parsePhrase(); Thread.sleep(300) },
        Triple("choice", true) { m -> m.phrase = "Завтра позвонить Ире в половине седьмого"; m.parsePhrase(); Thread.sleep(300) },
        Triple("replan", true) { m -> m.phrase = "Я задерживаюсь на час"; m.parsePhrase(); Thread.sleep(300) },
        Triple("detail", true) { m -> m.openDetail(m.firstId("Планёрка"), "x") },
        Triple("month", true) { m -> m.openMonth("month") },
        Triple("inbox", true) { m -> m.nav.reset(Route.Inbox) },
        Triple("focus", true) { m -> m.openFocus(m.firstId("Чтение"), "x") },
        Triple("meeting", true) { m -> m.openExampleMeeting() },
        Triple("editor", true) { m -> m.editEvent(m.firstId("Планёрка"), "x") },
    )

    @Test fun lightAndDark() = pairs.forEach { (name, demo, setup) ->
        for (dark in listOf(false, true)) shoot("90-$name-${if (dark) "dark" else "light"}", phone = true, dark = dark, demo = demo, at = 9 to 20, setup = setup)
    }

    @Test fun start() = shoot("01-start", demo = false)
    @Test fun startPhone() = shoot("01-start-phone", demo = false, phone = true)
    @Test fun inbox() = shoot("41-inbox", phone = true) { m -> m.phrase = "Завтра купить молоко. Позвонить маме"; m.parsePhrase(); Thread.sleep(300); m.keepUntimed(); m.acceptReview(); Thread.sleep(300); m.nav.reset(Route.Inbox) }
    @Test fun inboxEmpty() = shoot("41-inbox-empty", phone = true, demo = false) { m -> m.skipStart(); m.nav.reset(Route.Inbox) }
    @Test fun startVoice() = shoot("01-start-voice", demo = false, phone = true) { it.start(typed = true) }
    @Test fun startPlan() = shoot("01-start-plan", demo = false, phone = true) { m -> m.start(typed = true); m.phrase = "Завтра стоматолог в 10, купить хлеб и позвонить маме"; m.parsePhrase(); Thread.sleep(300) }
    @Test fun pickDate() = shoot("07-pick-date", phone = true) { it.newEvent(); it.pickDate() }
    @Test fun pickTime() = shoot("07-pick-time", phone = true, dark = true) { it.newEvent(); it.pickTime() }
    @Test fun startEnglish() = shoot("01-start-en", demo = false, phone = true, system = "en")
    @Test fun startPlanUkrainian() = shoot("01-start-plan-uk", demo = false, phone = true, system = "uk") { m -> m.start(typed = true); m.phrase = "Завтра стоматолог о 10, купити хліб і подзвонити мамі"; m.parsePhrase(); Thread.sleep(300) }
    @Test fun inboxEnglish() = shoot("41-inbox-en", phone = true, system = "en") { it.nav.reset(Route.Inbox) }
    @Test fun dayIntro() = shoot("02-day-intro", phone = true, height = 2000)
    @Test fun dayLeftovers() = shoot("02-day-leftovers", phone = true) { m ->
        val y = app.takt.domain.time.Days.shift(m.today, -1)
        kotlinx.coroutines.runBlocking {
            m.repo.update { d -> d.copy(events = d.events + Fixtures.event("Позвонить в банк", null, 15, date = y) + Fixtures.event("Отчёт клиенту", 20 * 60, 60, date = y) + Fixtures.event("Купить подарок", null, 30, date = app.takt.domain.time.Days.shift(m.today, -2))) }
        }
    }
    @Test fun dayAnswer() = shoot("02-day-answer", phone = true) { m -> m.phrase = "Когда я свободен сегодня?"; m.parsePhrase() }
    @Test fun dayAgenda() = shoot("02-day-agenda", phone = true) { m -> m.phrase = "Что у меня сегодня?"; m.parsePhrase() }
    @Test fun reviewArrange() = shoot("06-review-arrange", phone = true) { m -> m.phrase = "Завтра купить молоко. Позвонить маме. Написать отчёт на час"; m.parsePhrase(); Thread.sleep(300) }
    @Test fun reviewRich() = shoot("06-review-rich", phone = true, height = 1100) { m ->
        m.phrase = "Послезавтра в 10 стоматолог, после него зайти в аптеку, срочно позвонить в банк, сдать отчёт до 12, если будет время погулять"
        m.parsePhrase(); Thread.sleep(300)
    }
    @Test fun busyTime() = shoot("07-busy", phone = true) { m ->
        m.newEvent(); Thread.sleep(100)
        m.updateDraft { it.copy(title = "Звонок врачу", start = "11:30", flexible = false, duration = "30") }
        m.saveDraft(); Thread.sleep(300)
    }
    @Test fun dayNow() = shoot("02-day-now", phone = true, at = 9 to 20)
    @Test fun focus() = shoot("40-focus", phone = true, at = 9 to 20) { m -> m.openFocus(m.firstId("Чтение"), "x") }
    @Test fun meetingExample() = shoot("32-meeting-example", phone = true, height = 2200) { m -> m.openExampleMeeting() }
    @Test fun day() = listOf(320, 375, 390, 430).forEach { w -> shoot("02-day-$w", width = w) }
    @Test fun dayDark() = shoot("02-day-dark", dark = true)
    @Test fun dayLargeText() = shoot("02-day-text200", fontScale = 2f)
    @Test fun dayContrast() = shoot("02-day-contrast", highContrast = true)
    @Test fun dayLandscape() = shoot("02-day-landscape", width = 844, height = 390)
    @Test fun dayEmpty() = shoot("02-day-empty") { it.day = Fixtures.today.let { d -> app.takt.domain.time.Days.shift(d, 3) } }
    @Test fun month() = shoot("03-month") { it.openMonth("month") }
    @Test fun search() = shoot("29-search") { m -> m.setPageText(Fixtures.today, "Долгий обед и прогулка по парку"); m.searchQuery = "обед"; m.nav.push(Route.Search) }
    @Test fun meetingRecording() = shoot("32-meeting-rec", phone = true) { m -> m.openMeeting(m.firstId("Планёрка"), "x"); Thread.sleep(150); m.startRecording() }
    @Test fun meetingResult() = shoot("32-meeting-result", phone = true, height = 1700) { m ->
        m.openMeeting(m.firstId("Планёрка"), "x"); Thread.sleep(150); m.startRecording()
        Thread.sleep(200); m.markMoment(); m.stopRecording()
    }
    @Test fun meetingAsk() = shoot("32-meeting-ask", phone = true, height = 1900) { m ->
        m.openMeeting(m.firstId("Планёрка"), "x"); Thread.sleep(150); m.startRecording()
        Thread.sleep(200); m.stopRecording(); Thread.sleep(300); m.askMeeting("Что с макетами?")
    }
    @Test fun searchMeeting() = shoot("29-search-meeting", phone = true) { m ->
        m.openMeeting(m.firstId("Планёрка"), "x"); Thread.sleep(150); m.startRecording()
        Thread.sleep(200); m.stopRecording(); Thread.sleep(300); m.back(); m.searchQuery = "макеты"; m.nav.push(Route.Search)
    }
    @Test fun meetingsList() = shoot("32-meetings", phone = true) { m ->
        m.openMeeting(m.firstId("Планёрка"), "x"); Thread.sleep(150); m.startRecording()
        Thread.sleep(200); m.stopRecording(); Thread.sleep(300)
        m.meeting()?.let { mt -> mt.summary?.actions?.firstOrNull()?.let { m.toggleAction(mt.id, it) } }; Thread.sleep(200)
        m.back(); m.nav.push(Route.Meetings)
    }
    @Test fun meetingFromFile() = shoot("32-meeting-file", phone = true) { m ->
        m.receiveAudio("Планёрка_март.m4a", ByteArray(4000) { 2 }); Thread.sleep(400); m.transcribing = 50 to 140
    }
    @Test fun meetingListening() = shoot("32-meeting-play", phone = true, height = 1900) { m ->
        m.openMeeting(m.firstId("Планёрка"), "x"); Thread.sleep(150); m.startRecording()
        Thread.sleep(200); m.stopRecording(); Thread.sleep(300); m.playMeeting(62.0); Thread.sleep(300)
    }
    @Test fun meetingEmpty() = shoot("32-meeting-empty", phone = true) { m -> m.openMeeting(m.firstId("Йога"), "x") }
    @Test fun month320() = shoot("03-month-320", width = 320) { it.openMonth("month") }
    @Test fun week() = shoot("03-week", height = 1800) { it.openMonth("month"); it.weekMode = true }
    @Test fun week320En() = shoot("03-week-320-en", width = 320, height = 1800, system = "en") { m -> m.openMonth("month"); m.weekMode = true }
    @Test fun review320() = shoot("06-review-320", width = 320) {
        it.nav.push(Route.Add); it.openVoice()
        it.phrase = "Завтра в семь вечера скалодром на полтора часа, выдели синим. И в пять вечера забрать заказ"
        it.parsePhrase()
    }
    @Test fun loadError() = shoot("00-load-error", demo = false, document = "not json")
    @Test fun add() = shoot("04-add") { it.nav.push(Route.Add) }
    @Test fun voice() = shoot("05-voice") { it.nav.push(Route.Add); it.openVoice() }
    @Test fun review() = shoot("06-review") {
        it.nav.push(Route.Add); it.openVoice()
        it.phrase = "Завтра в семь вечера скалодром на полтора часа, выдели синим. И в пять вечера забрать заказ"
        it.parsePhrase()
    }
    @Test fun editor() = shoot("07-edit") { it.nav.push(Route.Add); it.newEvent() }
    @Test fun editorDark() = shoot("07-edit-dark", dark = true) { it.editEvent(it.firstId("Мой проект"), "x") }
    @Test fun detail() = shoot("08-detail") { it.openDetail(it.firstId("Мой проект"), "x") }
    @Test fun detailWide() = shoot("08-detail-wide", width = 1100, height = 760) { it.openDetail(it.firstId("Мой проект"), "x") }
    @Test fun dayIpad() = shoot("31-day-ipad", width = 1180, height = 820)
    @Test fun dayIpadPortrait() = shoot("31-day-ipad-portrait", width = 820, height = 1180)
    @Test fun files() = shoot("09-files") {
        it.editEvent(it.firstId("Мой проект"), "x"); it.addLink("https://www.figma.com/file/takt"); it.nav.push(Route.Files)
    }
    @Test fun stickers() = shoot("10-stickers") {
        it.editEvent(it.firstId("Мой проект"), "x"); it.openStickers("x"); it.addDecal("star"); it.addDecal("heart")
    }
    @Test fun scan() = shoot("11-scan") { it.nav.push(Route.Add); it.openScan() }
    @Test fun paperText() = shoot("12-text") { it.openScan(); it.paperText = "В аптеку\nЗа посылкой"; it.nav.push(Route.PaperText) }
    @Test fun plan() = shoot("13-plan") { it.openPlan("plan") }
    @Test fun proposal() = shoot("14-proposal") { it.openPlan("plan"); it.suggest() }
    @Test fun stats() = shoot("15-stats") { it.nav.push(Route.Stats) }
    @Test fun statsGlance() = shoot("15-stats-glance", phone = true, height = 2200) { m ->
        m.openMeeting(m.firstId("Планёрка"), "x"); Thread.sleep(150); m.startRecording()
        Thread.sleep(200); m.stopRecording(); Thread.sleep(300)
        m.phrase = "Запомни: код домофона 4512"; m.parsePhrase(); Thread.sleep(200)
        m.nav.push(Route.Stats)
    }
    @Test fun statsDark() = shoot("15-stats-dark", dark = true) { it.nav.push(Route.Stats) }
    @Test fun profile() = shoot("16-profile") { it.nav.reset(Route.Profile) }
    @Test fun transfer() = shoot("17-transfer") { it.openTransfer("x") }
    @Test fun theme() = shoot("18-theme") { it.setBackground("mint"); it.openTheme("x") }
    @Test fun backdrops() = listOf("dawn", "lavender", "dots", "grid", "confetti", "sky").forEach { k -> shoot("02-day-bg-$k") { it.setBackground(k) } }
    @Test fun backdropDark() = shoot("02-day-bg-mint-dark", dark = true) { it.setBackground("mint") }
    @Test fun quick() = shoot("19-quick") { it.openQuick(it.firstId("Мой проект")) }
    @Test fun stickerLibrary() = shoot("10-stickers-all", height = 1100) {
        it.editEvent(it.firstId("Мой проект"), "x"); it.openStickers("x"); listOf("sun", "moon", "cloud", "fire", "cup").forEach(it::addDecal)
    }
    @Test fun aiPhone() = shoot("20-ai-phone", height = 1000, phone = true) { it.nav.push(Route.Ai) }
    @Test fun ai() = shoot("20-ai", height = 1000) { it.updateCloud { c -> c.copy(key = "gsk_demo_key") }; it.nav.push(Route.Ai) }
    @Test fun page() = shoot("23-page", height = 1300) {
        it.openPage(Fixtures.today, "page"); it.setMood(Fixtures.today, 4)
        it.setPageText(Fixtures.today, "Наконец дочитал главу.\nОбед с Лизой — смеялись весь час.")
    }
    @Test fun pageDark() = shoot("23-page-dark", dark = true) { it.openPage(Fixtures.today, "page"); it.setMood(Fixtures.today, 2) }
    @Test fun dayNudge() = shoot("02-day-page", height = 1400)
    @Test fun monthMoods() = shoot("03-month-moods") { m ->
        (1..5).forEach { i -> m.setMood(app.takt.domain.time.Days.shift(Fixtures.today, -i * 2), 6 - i) }
        m.setMood(Fixtures.today, 5); m.openMonth("month")
    }
    @Test fun connect() = shoot("24-connect", phone = true, height = 1100) { it.setShowSystemCalendar(true); it.nav.push(Route.Profile); it.nav.push(Route.Connect) }
    @Test fun dayPhoneCalendar() = shoot("02-day-phonecal", phone = true, height = 1500) { it.setShowSystemCalendar(true) }
    @Test fun detailActions() = shoot("08-detail-phone", phone = true) { it.openDetail(it.firstId("Мой проект"), "x") }
    @Test fun people() = shoot("25-people", height = 1000) { m ->
        listOf("Лиза", "Миша Петров", "Оля").forEach { m.addPerson(it) }
        m.nav.push(Route.Profile); m.nav.push(Route.People)
    }
    @Test fun dayWithFriends() = shoot("02-day-friends") { m ->
        val liza = m.addPerson("Лиза")!!; val misha = m.addPerson("Миша")!!
        m.repo.let { r -> kotlinx.coroutines.runBlocking { r.update { d -> d.copy(events = d.events.map { e ->
            when (e.title) { "Обед с Лизой" -> e.copy(people = listOf(liza.id)); "Мой проект" -> e.copy(people = listOf(liza.id, misha.id)); else -> e }
        }) } } }
    }
    @Test fun editFriends() = shoot("07-edit-friends", height = 1300) { m ->
        m.addPerson("Лиза"); m.addPerson("Миша")
        m.editEvent(m.firstId("Обед с Лизой"), "x")
    }
    @Test fun monthLoad() = shoot("03-month-load") { m ->
        kotlinx.coroutines.runBlocking { m.repo.update { d ->
            val extra = listOf(1 to 60, 2 to 200, 3 to 300, 5 to 420, 8 to 90, 9 to 500).flatMap { (shift, min) ->
                listOf(app.takt.domain.model.TaktEvent(app.takt.ui.screens.newId(), "Дело", app.takt.domain.time.Days.shift(Fixtures.today, shift), 600, min, "Europe/Berlin"))
            }
            d.copy(events = d.events + extra)
        } }
        m.openMonth("month")
    }
    @Test fun story() = shoot("26-story", phone = true, height = 1250) { m -> m.toggleDone(m.firstId("Чтение")); m.nav.push(Route.Story) }
    @Test fun storyMood() = shoot("26-story-mood", phone = true, height = 1250) { m ->
        m.setMood(Fixtures.today, 4); m.nav.push(Route.Story)
    }
    @Test fun tik() = shoot("27-tik", phone = true, height = 1400) { m ->
        kotlinx.coroutines.runBlocking { m.repo.update { d -> d.copy(settings = d.settings.copy(tikUnlocked = listOf("cap", "glasses"), tikCostume = "glasses")) } }
        m.nav.push(Route.Profile); m.nav.push(Route.Tik)
    }
    @Test fun tikCostumes() = shoot("27-tik-cap", phone = true) { m ->
        kotlinx.coroutines.runBlocking { m.repo.update { d -> d.copy(settings = d.settings.copy(tikUnlocked = listOf("cap", "glasses", "bow", "crown"), tikCostume = "cap")) } }
        m.nav.push(Route.Profile); m.nav.push(Route.Tik)
    }
    @Test fun plusLarge() = shoot("30-plus-large-320", phone = true, width = 320, height = 2600, fontScale = 2f) { m -> m.nav.push(Route.Profile); m.nav.push(Route.Plus) }
    @Test fun connectLarge() = shoot("30-connect-large-320", phone = true, width = 320, height = 2600, fontScale = 2f) { it.setShowSystemCalendar(true); it.nav.push(Route.Profile); it.nav.push(Route.Connect) }
    @Test fun editorLarge() = shoot("30-edit-large-320", width = 320, height = 2000, fontScale = 2f) { it.editEvent(it.firstId("Мой проект"), "x") }
    @Test fun alertsLarge() = shoot("30-alerts-large-320", phone = true, width = 320, height = 1400, fontScale = 2f) { it.nav.push(Route.Alerts) }
    @Test fun tikLarge() = shoot("30-tik-large-320", phone = true, width = 320, height = 2600, fontScale = 2f) { m -> m.nav.push(Route.Tik) }
    @Test fun plus() = shoot("28-plus", phone = true, height = 1400) { m -> m.nav.push(Route.Profile); m.nav.push(Route.Plus) }
    @Test fun plusEnglish() = shoot("28-plus-en", phone = true, height = 1400) { m ->
        kotlinx.coroutines.runBlocking { m.repo.update { d -> d.copy(settings = d.settings.copy(language = "en")) } }
        m.nav.push(Route.Profile); m.nav.push(Route.Plus)
    }
    @Test fun dayUkrainian() = shoot("02-day-uk", phone = true, system = "uk")
    @Test fun profileUkrainian() = shoot("15-profile-uk-320", width = 320, phone = true, height = 1400) { m ->
        kotlinx.coroutines.runBlocking { m.repo.update { d -> d.copy(settings = d.settings.copy(language = "uk")) } }
        m.nav.reset(Route.Profile)
    }
    @Test fun monthUkrainian() = shoot("03-month-uk", phone = true) { m ->
        kotlinx.coroutines.runBlocking { m.repo.update { d -> d.copy(settings = d.settings.copy(language = "uk")) } }
        m.openMonth("month")
    }
    @Test fun dayEnglish() = shoot("02-day-en", phone = true, system = "en")
    @Test fun profileEnglish() = shoot("15-profile-en", phone = true, height = 1300) { m ->
        kotlinx.coroutines.runBlocking { m.repo.update { d -> d.copy(settings = d.settings.copy(language = "en")) } }
        m.nav.reset(Route.Profile)
    }
    @Test fun monthEnglish() = shoot("03-month-en", phone = true) { m ->
        kotlinx.coroutines.runBlocking { m.repo.update { d -> d.copy(settings = d.settings.copy(language = "en")) } }
        m.openMonth("month")
    }
    @Test fun alerts() = shoot("21-alerts", phone = true) { it.nav.push(Route.Profile); it.nav.push(Route.Alerts) }
    @Test fun profilePhone() = shoot("15-profile-phone", phone = true, height = 1100) { it.nav.reset(Route.Profile) }
    @Test fun lock() = shoot("22-lock", phone = true) { it.setLockApp(true); PhoneLock.leave?.invoke() }
}

private object PhoneReminders : app.takt.platform.Reminders {
    override suspend fun allow() = true
    override suspend fun allowed() = true
    override fun replace(items: List<app.takt.logic.Reminder>) {}
}

private object PhoneLock : app.takt.platform.AppLock {
    var leave: (() -> Unit)? = null
    override fun label() = "Face ID"
    override fun available() = true
    override fun unlock(reason: String, done: (Boolean) -> Unit) = done(reason.startsWith("Включить"))
    override fun onLeave(action: () -> Unit) { leave = action }
}

private object PhoneCalendar : app.takt.platform.SystemCalendar {
    override val label = "Календарь iPhone"
    override fun allowed() = true
    override suspend fun allow() = true
    override fun events(day: kotlinx.datetime.LocalDate, zone: String) = if (day == Fixtures.today) listOf(
        app.takt.platform.ForeignEvent("День рождения Ани", null, 1440, "Дни рождения", 0x8E8E93),
        app.takt.platform.ForeignEvent("Стоматолог", 16 * 60 + 45, 60, "Google · работа", 0x4285F4),
    ) else emptyList()
    override suspend fun add(e: app.takt.domain.model.TaktEvent) = "iCloud"
}

/** App Store prices as a person in the US would see them. */
object PhoneStore : app.takt.platform.Store {
    override suspend fun products(ids: List<String>) = listOf(
        app.takt.platform.StoreProduct(app.takt.logic.Plus.MONTH, "Takt Plus", "$1.99", "month"),
        app.takt.platform.StoreProduct(app.takt.logic.Plus.LIFETIME, "Takt Plus", "$24.99", ""),
        app.takt.platform.StoreProduct(app.takt.logic.Plus.YEAR, "Takt Plus", "$14.99", "year", trialDays = 7),
    )
    override suspend fun buy(id: String) = app.takt.platform.BuyResult.Bought
    override suspend fun owned() = emptySet<String>()
    override suspend fun restore() = emptySet<String>()
}

/** A player that is always at the second it was told, for screenshots and tests. */
class FakePlayer : app.takt.domain.contracts.SoundPlayer {
    var at = 0.0
    var on = false
    var loads = 0
    override suspend fun load(bytes: ByteArray, name: String): Double? { loads++; return 140.0 }
    override fun play(fromSecond: Double, rate: Float) { at = fromSecond; on = true }
    override fun pause() { on = false }
    override fun position() = at
    override fun isPlaying() = on
    override fun close() { on = false }
}

/** The phone model before it is downloaded. */
class FakePhoneAi(var ready: Boolean = false) : app.takt.domain.contracts.PhoneAi {
    override val name = "Qwen 2.5"
    override val megabytes = 1120
    override fun state() = if (ready) app.takt.domain.contracts.PhoneAiState.Ready else app.takt.domain.contracts.PhoneAiState.Missing
    override fun download(onProgress: (Float) -> Unit, onDone: (String?) -> Unit) { onProgress(1f); ready = true; onDone(null) }
    override fun cancel() {}
    override fun remove() { ready = false }
    override suspend fun complete(system: String, prompt: String, maxTokens: Int, json: Boolean): String = error("not in tests")
}

/** A meeting that says three pieces, then waits for «Готово» and gives a small audio file. */
class FakeMeeting(
    private val pieces: List<Pair<Int, String>> = listOf(
        0 to "Всем привет, начинаем планёрку по запуску. Сегодня обсуждаем сроки и дизайн.",
        50 to "Договорились, что релиз будет в марте. Дизайн экранов оставляем как есть.",
        100 to "Мише нужно подготовить макеты до пятницы. Лиза отправит отчёт клиенту завтра.",
    ),
) : app.takt.domain.contracts.MeetingRecorder {
    private var done: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    override fun availability() = app.takt.domain.contracts.Availability.Available
    override val sendsAudioOffDevice = false
    override fun record(locale: String) = kotlinx.coroutines.flow.flow {
        val d = kotlinx.coroutines.CompletableDeferred<Unit>().also { done = it }
        // A stop that came before the recording started still ends it.
        if (stopEarly) { stopEarly = false; d.complete(Unit) }
        emit(app.takt.domain.contracts.MeetingEvent.Started)
        pieces.forEach { (at, text) -> emit(app.takt.domain.contracts.MeetingEvent.Piece(at, text)) }
        emit(app.takt.domain.contracts.MeetingEvent.Level(0.7f))
        emit(app.takt.domain.contracts.MeetingEvent.Partial("И последнее — бюджет на рекламу"))
        d.await()
        done = null
        emit(app.takt.domain.contracts.MeetingEvent.Audio(ByteArray(6000) { 1 }, "audio/mp4", 140))
    }
    override fun pause() {}
    override fun resume() {}
    private var stopEarly = false
    override fun stop() { val d = done; if (d == null || d.isCompleted) stopEarly = true else d.complete(Unit) }

    /** A sound file: the same pieces, with progress; an empty file has no speech. */
    var filesRead = 0
    override val transcribesFiles = true
    override fun transcribe(bytes: ByteArray, name: String, locale: String) = kotlinx.coroutines.flow.flow {
        filesRead++
        if (bytes.isEmpty()) return@flow
        emit(app.takt.domain.contracts.MeetingEvent.Progress(0, 140))
        pieces.forEach { (at, text) ->
            emit(app.takt.domain.contracts.MeetingEvent.Piece(at, text))
            emit(app.takt.domain.contracts.MeetingEvent.Progress(minOf(140, at + 50), 140))
        }
    }
}
