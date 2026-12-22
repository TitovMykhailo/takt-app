package app.takt.ui

import androidx.compose.ui.test.*
import app.takt.Appearance
import app.takt.Fixtures
import app.takt.TaktApp
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.SpeechEvent
import app.takt.domain.contracts.SpeechRecognizer
import app.takt.platform.AppLock
import app.takt.platform.PlatformServices
import app.takt.platform.SecretStore
import app.takt.ui.screens.AppModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Hands-free voice, the Face ID lock and the Keychain key. */
@OptIn(ExperimentalTestApi::class)
class ComfortTest {
    private val doc = MemoryDocumentStore()

    private class SaysOnce(val text: String) : SpeechRecognizer {
        var started = 0
        override fun availability(): Availability = Availability.Available
        override fun listen(locale: String): Flow<SpeechEvent> { started++; return flowOf(SpeechEvent.Partial(text), SpeechEvent.Final(text)) }
        override fun stop() {}
        override val sendsAudioOffDevice: Boolean = false
    }

    private class FakeLock(var answer: Boolean) : AppLock {
        var asked = 0
        var leave: (() -> Unit)? = null
        override fun label() = "Face ID"
        override fun available() = true
        override fun unlock(reason: String, done: (Boolean) -> Unit) { asked++; done(answer) }
        override fun onLeave(action: () -> Unit) { leave = action }
    }

    private class Keychain : SecretStore {
        val items = mutableMapOf<String, String>()
        override fun read(name: String) = items[name]
        override fun write(name: String, value: String?) { if (value == null) items.remove(name) else items[name] = value }
    }

    @Test
    fun voiceStartsAndOpensReviewByItself() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        val speech = SaysOnce("Завтра в семь вечера скалодром")
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), speech = speech, clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, appearance = Appearance(dark = false, reduceMotion = true)) }
        waitForIdle()
        // First launch: «Рассказать о делах» goes straight to the voice screen.
        onNodeWithText("Рассказать о делах").performClick()
        waitForIdle()
        // No taps: listening started on its own, and after the final text the plan opened: step 3 of 3.
        assertEquals(1, speech.started)
        onNodeWithText("Скалодром").assertExists()
        onNodeWithText("Твой день готов").assertExists()
        onNodeWithText("Сохранить мой день").performClick()
        waitForIdle()
        onNodeWithText("Скалодром").assertExists()
    }

    @Test
    fun lockClosesAndOpensWithFaceId() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        val lock = FakeLock(answer = false)
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), lock = lock, clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        lock.answer = true
        model!!.setLockApp(true)
        waitForIdle()
        assertTrue(model!!.data.value.settings.lockApp)
        lock.answer = false
        lock.leave!!.invoke()
        waitForIdle()
        assertTrue(model!!.locked)
        onNodeWithText("Такт закрыт").assertExists()
        onNodeWithText("Йога").assertDoesNotExist()
        lock.answer = true
        onNodeWithText("Открыть по Face ID").performClick()
        waitForIdle()
        assertFalse(model!!.locked)
        onNodeWithText("Йога").assertExists()
    }

    @Test
    fun cloudKeyMovesToKeychain() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        // An older version kept the key in the settings file.
        doc.text = null
        val keychain = Keychain()
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), secrets = keychain, clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        model!!.updateCloud { it.copy(key = "gsk_test_123") }
        waitForIdle()
        assertEquals("gsk_test_123", keychain.items["cloud-key"])
        assertEquals("gsk_test_123", model!!.cloud().key)
        assertFalse(doc.text!!.contains("gsk_test_123"))
    }

    @Test
    fun journalPageKeepsMoodTextAndDropsEmptyPages() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(20, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        // The journal lives in «Ещё»: its page asks how the day went.
        model!!.openPage(Fixtures.today, "page")
        waitForIdle()
        onNodeWithContentDescription("Хорошо").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitForIdle()
        onNodeWithText("Настроение: хорошо").assertExists()
        val m = model!!
        m.setPageText(Fixtures.today, "Тёплый вечер")
        waitForIdle()
        assertEquals(4, m.page(Fixtures.today).mood)
        assertTrue(doc.text!!.contains("Тёплый вечер"))
        // Tapping the same face again clears it; with no text the page disappears.
        m.setMood(Fixtures.today, 4)
        m.setPageText(Fixtures.today, "")
        waitForIdle()
        assertTrue(m.data.value.pages.isEmpty())
    }

    @Test
    fun phraseFromSiriOpensReviewEvenBeforeLoad() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var deliver: ((String) -> Unit)? = null
        val inbox = app.takt.platform.Inbox { deliver = it }
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), inbox = inbox, clock = Fixtures.clock(8, 0))
        // Siri hands over the phrase while the app is still starting.
        setContent { TaktApp(services, appearance = Appearance(dark = false, reduceMotion = true)) }
        deliver!!.invoke("Завтра в семь вечера скалодром")
        waitForIdle()
        onNodeWithText("Скалодром").assertExists()
        onNodeWithText("Сохранить план").assertExists()
    }

    @Test
    fun phoneCalendarEventsShowOnTheDay() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        val sys = object : app.takt.platform.SystemCalendar {
            var added = 0
            override val label = "Календарь iPhone"
            override fun allowed() = true
            override suspend fun allow() = true
            override fun events(day: kotlinx.datetime.LocalDate, zone: String) = if (day == Fixtures.today) listOf(
                app.takt.platform.ForeignEvent("Стоматолог", 16 * 60, 60, "Google", 0x4285F4),
                // Sent from Takt earlier: not shown twice.
                app.takt.platform.ForeignEvent("Йога", 18 * 60 + 30, 60, "iCloud", 0x34C759),
            ) else emptyList()
            override suspend fun add(e: app.takt.domain.model.TaktEvent): String { added++; return "Google" }
        }
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), systemCalendar = sys, clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        model!!.setShowSystemCalendar(true)
        waitForIdle()
        onNodeWithText("Стоматолог").performScrollTo().assertExists()
        onNodeWithText("Google").assertExists()
        onAllNodesWithText("Йога").assertCountEquals(1)
        model!!.addToSystemCalendar(model!!.data.value.events.first().id)
        waitForIdle()
        assertEquals(1, sys.added)
    }

    @Test
    fun planningGoesAroundThePhoneCalendar() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        // A work calendar fills 9:00–13:00 tomorrow; Takt's loose task must not land on top of it, and it is never edited.
        val tomorrow = app.takt.domain.time.Days.shift(Fixtures.today, 1)
        val sys = object : app.takt.platform.SystemCalendar {
            override val label = "Календарь iPhone"
            override fun allowed() = true
            override suspend fun allow() = true
            override fun events(day: kotlinx.datetime.LocalDate, zone: String) =
                if (day == tomorrow) listOf(app.takt.platform.ForeignEvent("Работа: планирование", 9 * 60, 240, "Work", 0x4285F4)) else emptyList()
            override suspend fun add(e: app.takt.domain.model.TaktEvent): String = error("planning must not write to the phone calendar")
        }
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), systemCalendar = sys, clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = false, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        m.setShowSystemCalendar(true)
        waitForIdle()
        m.phrase = "завтра написать отчёт"
        m.parsePhrase()
        waitUntil(timeoutMillis = 5_000) { m.nav.current == app.takt.ui.nav.Route.Review }
        val start = app.takt.domain.text.Ru.parseTime(m.review.items.single().start)!!
        assertTrue(start >= 13 * 60, "placed after the work block, got $start")
    }

    @Test
    fun friendsInvitationOpensAsReviewAndAddsPeople() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var file: ((String, ByteArray) -> Unit)? = null
        val inbox = object : app.takt.platform.Inbox {
            override fun listen(onText: (String) -> Unit) {}
            override fun listenFiles(onFile: (String, ByteArray) -> Unit) { file = onFile }
        }
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), inbox = inbox, clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val invite = app.takt.logic.Invite.build(Fixtures.event("Кино", 20 * 60, 120, app.takt.domain.model.EventColor.Pink), Fixtures.clock().now(), "Миша", listOf("Оля"))
        file!!.invoke("Кино.ics", invite.ics.encodeToByteArray())
        waitForIdle()
        onNodeWithText("Приглашение от Миша").assertExists()
        onNodeWithText("С Миша, Оля").assertExists()
        onNodeWithText("Сохранить план").performClick()
        waitForIdle()
        val m = model!!
        assertEquals(listOf("Миша", "Оля"), m.data.value.people.map { it.name })
        val kino = m.data.value.events.first { it.title == "Кино" }
        assertEquals(2, kino.people.size)
        assertEquals(app.takt.domain.model.EventColor.Pink, kino.color)
    }

    @Test
    fun tappedNotificationOpensTheEventOrThePage() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var open: ((String) -> Unit)? = null
        val inbox = object : app.takt.platform.Inbox {
            override fun listen(onText: (String) -> Unit) {}
            override fun listenOpen(onTarget: (String) -> Unit) { open = onTarget }
        }
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), inbox = inbox, clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        val e = m.data.value.events.first()
        open!!.invoke("event:${e.id}")
        waitForIdle()
        assertEquals(app.takt.ui.nav.Route.Detail(e.id), m.nav.current)
        open!!.invoke("page:${Fixtures.today}")
        waitForIdle()
        assertEquals(app.takt.ui.nav.Route.Page, m.nav.current)
        assertEquals(Fixtures.today, m.pageDay)
        // The «Сказать дело» widget.
        open!!.invoke("voice")
        waitForIdle()
        assertEquals(app.takt.ui.nav.Route.Voice, m.nav.current)
    }

    @Test
    fun controlCenterStartsARecordingThatShowsOnTheLockScreen() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var open: ((String) -> Unit)? = null
        val inbox = object : app.takt.platform.Inbox {
            override fun listen(onText: (String) -> Unit) {}
            override fun listenOpen(onTarget: (String) -> Unit) { open = onTarget }
        }
        val cards = mutableListOf<app.takt.logic.NowCard?>()
        val live = object : app.takt.platform.LiveActivity {
            override fun available() = true
            override fun show(card: app.takt.logic.NowCard?) { cards += card }
        }
        var model: AppModel? = null
        val services = PlatformServices(
            PlatformStorage(doc, MemoryBlobStore(), "тест"), inbox = inbox, liveActivity = live, meeting = FakeMeeting(), clock = Fixtures.clock(8, 0),
        )
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        open!!.invoke("meeting:new")
        waitUntil(timeoutMillis = 5_000) { m.recording }
        assertEquals(app.takt.ui.nav.Route.Meeting, m.nav.current)
        waitUntil(timeoutMillis = 5_000) { cards.lastOrNull()?.recording == true }
        val card = cards.last()!!
        assertEquals("Встреча", card.title)
        // A second tap while recording only brings the recording back.
        m.back(); waitForIdle()
        open!!.invoke("meeting:new")
        waitForIdle()
        assertEquals(app.takt.ui.nav.Route.Meeting, m.nav.current)
        assertEquals(1, m.data.value.meetings.size)
        m.pauseRecording()
        waitUntil(timeoutMillis = 5_000) { cards.last()?.next == "Пауза" }
        m.stopRecording()
        waitUntil(timeoutMillis = 5_000) { !m.recording }
        waitUntil(timeoutMillis = 5_000) { cards.last()?.recording != true }
    }

    @Test
    fun aVoiceMemoSharedToTaktBecomesAMeetingWithText() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var file: ((String, ByteArray) -> Unit)? = null
        val inbox = object : app.takt.platform.Inbox {
            override fun listen(onText: (String) -> Unit) {}
            override fun listenFiles(onFile: (String, ByteArray) -> Unit) { file = onFile }
        }
        val rec = FakeMeeting()
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), inbox = inbox, meeting = rec, clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        file!!.invoke("Планёрка_март.m4a", ByteArray(4000) { 2 })
        waitUntil(timeoutMillis = 5_000) { m.meeting()?.summary != null }
        assertEquals(app.takt.ui.nav.Route.Meeting, m.nav.current)
        val mt = m.meeting()!!
        val e = m.data.value.events.first { it.id == mt.eventId }
        assertEquals("Планёрка март", e.title)
        assertEquals(3, mt.pieces.size)
        assertEquals(140, mt.seconds)
        assertTrue(e.attachments.any { it is app.takt.domain.model.Attachment.File && it.blobId == mt.audio && it.mime == "audio/mp4" })
        assertEquals(null, m.transcribing)
        // «Расшифровать заново» reads the same sound again; the text is replaced, not doubled.
        m.retranscribe()
        waitForIdle()
        onNodeWithText("Расшифровать", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) { rec.filesRead == 2 && m.transcribing == null }
        assertEquals(3, m.meeting()!!.pieces.size)
        onNodeWithText("Расшифровать заново", useUnmergedTree = true).assertExists()
        // A task ticked off leaves the open ones and shows as done in the shared notes.
        waitUntil(timeoutMillis = 10_000) { m.meeting()?.summary != null }
        val first = m.meeting()!!.openActions.first()
        val before = m.meeting()!!.openActions.size
        m.toggleAction(m.meeting()!!.id, first)
        waitUntil(timeoutMillis = 5_000) { m.meeting()!!.openActions.size == before - 1 }
        assertTrue(app.takt.logic.Meetings.markdown(m.meeting()!!, null).contains("- [x] $first"))
        m.toggleAction(m.meeting()!!.id, first)
        waitUntil(timeoutMillis = 5_000) { m.meeting()!!.openActions.size == before }
    }

    @Test
    fun aTranscriptLinePlaysTheMeetingFromThatSecond() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        val player = FakePlayer()
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), meeting = FakeMeeting(), player = player, clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        m.openMeeting(null, "test")
        waitUntil(timeoutMillis = 20_000) { m.recording }
        m.stopRecording()
        waitUntil(timeoutMillis = 20_000) { !m.recording && m.meeting()?.audio?.isNotEmpty() == true }
        waitForIdle()
        onAllNodesWithText("0:50", useUnmergedTree = true).onFirst().performScrollTo().performClick()
        waitUntil(timeoutMillis = 20_000) { m.playing }
        assertEquals(50.0, player.at)
        player.at = 70.0
        waitUntil(timeoutMillis = 20_000) { m.playAt >= 69.9 }
        m.cyclePlayRate()
        assertEquals(1.5f, m.playRate)
        m.pausePlayback()
        assertFalse(player.on)
        // Leaving the meeting stops the sound.
        m.back(); waitForIdle()
        assertFalse(m.playing)
    }

    @Test
    fun rememberSaysAThoughtToTheJournal() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 5))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        val events = m.data.value.events.size
        m.phrase = "Запомни: код домофона 4512"
        m.parsePhrase()
        waitUntil(timeoutMillis = 5_000) { m.data.value.pages.any { it.date == m.today && it.text.contains("09:05 Код домофона 4512") } }
        assertEquals(events, m.data.value.events.size)
        assertEquals(app.takt.ui.nav.Route.Day, m.nav.current)
        onNodeWithText("Записал в дневник: Код домофона 4512", useUnmergedTree = true).assertExists()
    }

    @Test
    fun yesterdaysUndoneTasksMoveToTodayWithOneTap() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        val yesterday = app.takt.domain.time.Days.shift(m.today, -1)
        runBlocking {
            m.repo.update { d ->
                d.copy(events = d.events.filter { it.date < m.today && !it.done }.map { it.copy(done = true) }.let { old -> d.events.filter { e -> old.none { it.id == e.id } } + old } +
                    Fixtures.event("Позвонить в банк", null, 15, date = yesterday, id = "bank") +
                    Fixtures.event("Отчёт клиенту", 20 * 60, 60, date = yesterday, id = "report"))
            }
        }
        waitForIdle()
        onNodeWithText("С прошлых дней осталось: 2 дела", useUnmergedTree = true).assertExists()
        onNodeWithText("Перенести на сегодня", useUnmergedTree = true).performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { m.data.value.events.first { it.id == "bank" }.date == m.today }
        val report = m.data.value.events.first { it.id == "report" }
        assertEquals(m.today, report.date)
        // 20:00 is still ahead at 9:00 and free today: the time stays.
        assertEquals(20 * 60, report.startMinute)
        // A task without a time gets a free window today instead of waiting.
        assertTrue((m.data.value.events.first { it.id == "bank" }.startMinute ?: 0) >= 9 * 60)
        waitForIdle()
        onNodeWithText("С прошлых дней осталось: 2 дела", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun askingWhenImFreeShowsTheWindowsAndATapPlansThere() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        val events = m.data.value.events.size
        m.phrase = "Когда я свободен завтра?"
        m.parsePhrase()
        waitForIdle()
        assertEquals(app.takt.domain.time.Days.shift(m.today, 1), m.day)
        assertEquals(events, m.data.value.events.size)
        onNodeWithText("Свободное время", useUnmergedTree = true).assertExists()
        // Tomorrow is empty in the demo: one window, the whole day.
        onNodeWithText("08:00–22:00", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(app.takt.ui.nav.Route.Voice, m.nav.current)
        assertEquals("08:00 ", m.phrase)
    }

    @Test
    fun aBrainDumpIsPlannedBeforeSavingAndSavedWithOneTap() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        m.phrase = "Завтра купить молоко. Позвонить маме. Написать отчёт на час"
        m.parsePhrase()
        waitUntil(timeoutMillis = 5_000) { m.nav.current == app.takt.ui.nav.Route.Review }
        // The plan is ready on the review: every task already has a suggested time.
        assertEquals(3, m.review.items.count { it.proposed })
        onNodeWithText("Сохранить план", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) {
            val tomorrow = app.takt.domain.time.Days.shift(m.today, 1)
            val added = m.data.value.events.filter { it.date == tomorrow }
            added.size == 3 && added.all { it.startMinute != null }
        }
        val tomorrow = m.data.value.events.filter { it.date == app.takt.domain.time.Days.shift(m.today, 1) }.sortedBy { it.startMinute }
        // Spread over the working day with room between them, never overlapping.
        assertTrue(tomorrow.first().startMinute!! >= 540)
        assertTrue(tomorrow.zipWithNext().all { (a, b) -> b.startMinute!! - (a.startMinute!! + a.durationMin) >= 30 })
        tomorrow.forEach { assertEquals(null, app.takt.logic.Conflicts.overlap(it, tomorrow)) }
    }

    @Test
    fun aSpokenPlanKeepsOrderDeadlinesAndUrgency() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        m.phrase = "Послезавтра в 10 стоматолог, после него зайти в аптеку, если будет время погулять, срочно позвонить в банк, сдать отчёт до 12"
        m.parsePhrase()
        waitUntil(timeoutMillis = 5_000) { m.nav.current == app.takt.ui.nav.Route.Review }
        val byTitle = m.review.items.associateBy { it.title }
        fun at(t: String) = app.takt.domain.text.Ru.parseTime(byTitle.getValue(t).start)!!
        assertEquals(600, at("Стоматолог"))
        // Right after the dentist (≈ 1 h, estimated from the kind of task) and a 10-minute break.
        assertEquals(670, at("Зайти в аптеку"))
        // The report (≈ 1.5 h) still ends by noon.
        assertTrue(at("Сдать отчёт") + byTitle.getValue("Сдать отчёт").duration.toInt() <= 720)
        assertTrue(at("Позвонить в банк") < at("Погулять"), "urgent before optional")
        // Urgent: the first free window of the day, before the other loose tasks.
        assertTrue(at("Позвонить в банк") < at("Сдать отчёт"), "urgent first")
        assertTrue(byTitle.getValue("Сдать отчёт").event.note.contains("12:00"))
        assertTrue(byTitle.getValue("Погулять").event.note.contains("Если будет время"))
    }

    @Test
    fun theStartExampleIsWhatThePlannerReallyDoes() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 0))
        setContent { TaktApp(services, demo = false, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        m.phrase = "Завтра стоматолог в 10, купить хлеб и позвонить маме"
        m.parsePhrase()
        settle { m.nav.current == app.takt.ui.nav.Route.Review }
        // The onboarding card shows 10:00, 12:00 and 18:00: the same as a real empty day gives.
        assertEquals(listOf("10:00", "12:00", "18:00"), m.review.items.map { it.start })
    }

    @Test
    fun aBusyTimeOffersTheNearestFreeOneFirst() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(7, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        val busy = m.data.value.events.first { it.date == m.today && it.startMinute != null }
        m.newEvent(); waitForIdle()
        m.updateDraft { it.copy(title = "Звонок", start = app.takt.domain.text.Ru.time(busy.startMinute!!), flexible = false, duration = "30") }
        m.saveDraft()
        settle { m.alert is app.takt.ui.components.AlertState && (m.alert as app.takt.ui.components.AlertState).current != null }
        onNodeWithText("Поставить на", substring = true, useUnmergedTree = true).performClick()
        settle { m.data.value.events.any { it.title == "Звонок" } }
        val saved = m.data.value.events.first { it.title == "Звонок" }
        assertTrue(saved.startMinute!! >= busy.startMinute!!)
        assertEquals(null, app.takt.logic.Conflicts.overlap(saved, m.data.value.events))
    }

    @Test
    fun dateAndTimeArePickedWithTapsNotTyped() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        m.newEvent(); waitForIdle()
        onNodeWithContentDescription("Выбрать дату", useUnmergedTree = true).performClick(); waitForIdle()
        onNodeWithText("Завтра", useUnmergedTree = true).performClick(); waitForIdle()
        assertEquals(app.takt.domain.text.Ru.numeric(app.takt.domain.time.Days.shift(m.today, 1)), m.draft!!.date)
        onNodeWithContentDescription("Выбрать время", useUnmergedTree = true).performClick(); waitForIdle()
        onNodeWithText("18", useUnmergedTree = true).performClick()
        onNodeWithText(":30", useUnmergedTree = true).performClick()
        onNodeWithText("Готово", useUnmergedTree = true).performClick(); waitForIdle()
        assertEquals("18:30", m.draft!!.start)
        assertEquals(null, m.picker)
    }

    @Test
    fun lateAtNightTasksWithoutADayAreSuggestedForTomorrow() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(22, 30))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        val tomorrow = app.takt.domain.time.Days.shift(m.today, 1)
        m.phrase = "Купить хлеб. Позвонить маме"
        m.parsePhrase()
        waitUntil(timeoutMillis = 5_000) { m.nav.current == app.takt.ui.nav.Route.Review }
        assertTrue(m.review.items.all { it.movedToTomorrow && it.event.date == tomorrow && it.start.isNotBlank() })
        onNodeWithText("На сегодня времени уже нет — поставил на завтра: 2 дела. Всё можно изменить.", useUnmergedTree = true).assertExists()
        // «Оставить без времени» keeps them on today.
        m.keepUntimed()
        assertTrue(m.review.items.all { it.event.date == m.today && it.start.isBlank() })
        m.back(); waitForIdle()
        // A day said out loud is never moved.
        m.phrase = "Сегодня купить хлеб"
        m.parsePhrase()
        waitUntil(timeoutMillis = 5_000) { m.nav.current == app.takt.ui.nav.Route.Review }
        assertTrue(m.review.items.single().let { it.event.date == m.today && !it.proposed })
    }

    @Test
    fun aPlanItemIsChangedInTheSameEditorAndSavedWithThePlan() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        m.phrase = "Завтра купить молоко. Позвонить маме"
        m.parsePhrase()
        waitUntil(timeoutMillis = 5_000) { m.nav.current == app.takt.ui.nav.Route.Review }
        onNodeWithText("Позвонить маме", useUnmergedTree = true).performClick()
        waitForIdle()
        onNodeWithText("Изменить дело", useUnmergedTree = true).assertExists()
        onNode(hasSetTextAction() and hasContentDescription("Название")).performTextReplacement("Позвонить бабушке")
        onNodeWithText("Готово", useUnmergedTree = true).performClick()
        waitForIdle()
        // Back on the plan, nothing saved yet.
        assertEquals(app.takt.ui.nav.Route.Review, m.nav.current)
        assertTrue(m.data.value.events.none { it.title == "Позвонить бабушке" })
        onNodeWithText("Сохранить план", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) { m.data.value.events.any { it.title == "Позвонить бабушке" && it.startMinute != null } }
    }

    @Test
    fun theFocusTimerCountsDownTheCurrentTaskAndDoneClosesIt() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 20))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        // «Чтение» 9:00–10:00 is going on: 40 minutes left.
        onNodeWithText("Осталось 40 мин", useUnmergedTree = true).assertExists()
        onNodeWithText("Начать фокус", useUnmergedTree = true).performClick()
        waitForIdle()
        assertTrue(m.nav.current is app.takt.ui.nav.Route.Focus)
        onNodeWithText("40:00", useUnmergedTree = true).assertExists()
        onNodeWithText("+10 минут", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) { m.data.value.events.first { it.title == "Чтение" }.durationMin == 70 }
        onNodeWithText("Готово", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) { m.data.value.events.first { it.title == "Чтение" }.done }
        assertEquals(app.takt.ui.nav.Route.Day, m.nav.current)
    }

    @Test
    fun theHomeScreenWidgetShowsTheLastMeetingAndOpensIt() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        val glances = mutableListOf<app.takt.platform.MeetingGlance?>()
        val live = object : app.takt.platform.LiveActivity {
            override fun available() = false
            override fun show(card: app.takt.logic.NowCard?) {}
            override fun lastMeeting(glance: app.takt.platform.MeetingGlance?) { glances += glance }
        }
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), liveActivity = live, meeting = FakeMeeting(), clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        m.openMeeting(null, "test")
        settle { m.recording }
        m.stopRecording()
        settle { glances.lastOrNull()?.tasks == "Открыто: 2 задачи" }
        val g = glances.last()!!
        assertEquals("Встреча", g.title)
        assertEquals("Договорились, что релиз будет в марте.", g.line)
        val mt = m.meeting()!!
        mt.summary!!.actions.forEach { m.toggleAction(mt.id, it) }
        settle { glances.lastOrNull()?.tasks == "Все задачи сделаны" }
        // A tap on the widget opens that meeting.
        m.back(); waitForIdle()
        m.openTarget("meeting:" + g.eventId)
        settle { m.nav.current == app.takt.ui.nav.Route.Meeting }
        assertEquals(mt.id, m.meetingId)
    }

    @Test
    fun theRatingIsAskedAfterTheThirdHappyMomentOnly() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var asked = 0
        val store = object : app.takt.platform.Store {
            override suspend fun products(ids: List<String>) = emptyList<app.takt.platform.StoreProduct>()
            override suspend fun buy(id: String) = app.takt.platform.BuyResult.Failed
            override suspend fun owned() = emptySet<String>()
            override suspend fun restore() = emptySet<String>()
            override fun askForReview() { asked++ }
        }
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), store = store, meeting = FakeMeeting(), clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        suspend fun meeting() {
            m.openMeeting(null, "test")
            settle { m.recording }
            m.stopRecording()
            settle { !m.recording && !m.summarizing && m.meeting()?.summary != null }
            m.back(); waitForIdle()
        }
        meeting(); meeting()
        mainClock.advanceTimeBy(3000); waitForIdle()
        assertEquals(0, asked)
        meeting()
        settle { asked == 1 }
        assertEquals(3, m.data.value.settings.goodMoments)
    }

    @Test
    fun threeDaysWithTasksWinTiksFirstCostume() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        kotlinx.coroutines.runBlocking {
            m.repo.update { d ->
                val past = (1..2).map { Fixtures.event("Прогулка", 9 * 60, date = app.takt.domain.time.Days.shift(Fixtures.today, -it), done = true) }
                d.copy(events = d.events.map { if (it.date == Fixtures.today) it.copy(done = false) else it } + past)
            }
        }
        waitForIdle()
        m.toggleDone(m.data.value.events.first { it.date == Fixtures.today }.id)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Новый костюм для Тика!", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Надеть", useUnmergedTree = true).performClick()
        waitForIdle()
        waitUntil(timeoutMillis = 3_000) { m.data.value.settings.tikCostume == "cap" }
        assertEquals(listOf("cap"), m.data.value.settings.tikUnlocked)
    }

    @Test
    fun aWeekAwayLosesNothingAndIsWelcomedBack() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        kotlinx.coroutines.runBlocking {
            m.repo.update { d ->
                // Two days with tasks ten days ago, then nothing.
                val past = (9..10).map { Fixtures.event("Прогулка", 9 * 60, date = app.takt.domain.time.Days.shift(Fixtures.today, -it), done = true) }
                d.copy(events = d.events.filter { it.date >= Fixtures.today }.map { it.copy(done = false) } + past)
            }
        }
        waitForIdle()
        m.toggleDone(m.data.value.events.first { it.date == Fixtures.today }.id)
        settle { m.toast.current?.text?.startsWith("С возвращением") == true }
        // Three days with tasks: the first costume, although the days were not in a row.
        settle { onAllNodesWithText("Новый костюм для Тика!", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(3, m.tikDays())
    }

    @Test
    fun tileDraggedOntoADayMovesThereAndStillPressOpensQuickActions() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(doc, MemoryBlobStore(), "тест"), clock = Fixtures.clock(8, 0))
        setContent { TaktApp(services, demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        val m = model!!
        val id = m.data.value.events.first { it.title == "Йога" }.id
        val tile = onNode(hasContentDescription("Йога, ", substring = true) and hasClickAction()).performScrollTo()
        tile.performTouchInput { down(center); advanceEventTime(1000); moveBy(androidx.compose.ui.geometry.Offset(0f, 2f)) }
        waitForIdle()
        val target = onNodeWithContentDescription("Перенести на Вторник, 22 декабря").fetchSemanticsNode().boundsInRoot.center
        val from = tile.fetchSemanticsNode().boundsInRoot.topLeft
        tile.performTouchInput { moveTo(target - from, delayMillis = 100); up() }
        waitForIdle()
        assertEquals(kotlinx.datetime.LocalDate(2026, 12, 22), m.data.value.events.first { it.id == id }.date)
        onNodeWithText("Перетащи на день").assertDoesNotExist()
        assertEquals(null, m.quick)

        // A long press without moving: the quick actions, as before.
        val other = onNode(hasContentDescription("Зарядка, ", substring = true) and hasClickAction()).performScrollTo()
        other.performTouchInput { down(center); advanceEventTime(1000); up() }
        waitForIdle()
        assertEquals(m.data.value.events.first { it.title == "Зарядка" }.id, m.quick)
        assertEquals(Fixtures.today, m.data.value.events.first { it.title == "Зарядка" }.date)
    }
}

/** Waits for a condition while moving the test clock: background work with delays finishes on a slow machine too. */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.settle(timeoutMillis: Long = 60_000, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMillis
    while (!cond()) {
        if (System.currentTimeMillis() > end) throw AssertionError("Не дождался условия за $timeoutMillis мс")
        mainClock.advanceTimeBy(100)
        Thread.sleep(10)
    }
}
