package app.takt.logic.server

import app.takt.Fixtures
import app.takt.data.CalendarRepository
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import app.takt.logic.CloudSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app's side of Takt Cloud: two devices of one person through the server, as the app runs them. */
class ServerSyncTest {
    private var n = 0

    private inner class Phone(val server: FakeTaktServer, scope: CoroutineScope, val secrets: MemorySecrets = MemorySecrets()) {
        val repo = CalendarRepository(PlatformStorage(MemoryDocumentStore(), MemoryBlobStore(), "тест"), { "Europe/Berlin" }, { "id${++n}" })
        val session = ServerSession(server.http, secrets, { server.now })
        val drive = ServerDrive(session, scope)
        val sync = CloudSync(repo, drive, CalendarRepository.SERVER_BASE_BLOB) { "n${++n}" }
        suspend fun titles() = repo.data.value.events.map { it.title }.sorted()
        suspend fun add(title: String, id: String) = repo.update { it.copy(events = it.events + Fixtures.event(title, 9 * 60, id = id)) }
    }

    private suspend fun pair(server: FakeTaktServer, scope: CoroutineScope): Pair<Phone, Phone> {
        val iphone = Phone(server, scope).also { it.repo.load() }
        val mac = Phone(server, scope).also { it.repo.load() }
        iphone.session.createAccount("iPhone", "ios")
        mac.session.join(iphone.session.pairCode(), "Mac", "macos")
        return iphone to mac
    }

    @Test
    fun aTaskMadeOnOneDeviceAppearsOnTheOtherAndBack() = runTest {
        val server = FakeTaktServer()
        val (iphone, mac) = pair(server, backgroundScope)
        assertEquals(iphone.session.userId, mac.session.userId)
        iphone.add("Стоматолог", "e1")
        assertIs<CloudSync.Outcome.Done>(iphone.sync.run())
        assertIs<CloudSync.Outcome.Done>(mac.sync.run())
        assertEquals(listOf("Стоматолог"), mac.titles())
        mac.repo.update { d -> d.copy(events = d.events.map { it.copy(title = "Стоматолог в 11") }) }
        mac.sync.run(); iphone.sync.run()
        assertEquals(listOf("Стоматолог в 11"), iphone.titles())
        // Nothing doubles however often it runs.
        repeat(3) { iphone.sync.run(); mac.sync.run() }
        assertEquals(1, iphone.repo.data.value.events.size)
        assertEquals(1, mac.repo.data.value.events.size)
    }

    @Test
    fun changesMadeOfflineWaitAndLeaveWhenTheNetworkReturns() = runTest {
        val server = FakeTaktServer()
        val (iphone, mac) = pair(server, backgroundScope)
        iphone.add("Йога", "a"); iphone.sync.run(); mac.sync.run()
        server.offline = true
        iphone.add("Аптека", "b")
        assertIs<CloudSync.Outcome.Failed>(iphone.sync.run())
        // Nothing lost while offline: the change is on the device.
        assertEquals(listOf("Аптека", "Йога"), iphone.titles())
        server.offline = false
        assertIs<CloudSync.Outcome.Done>(iphone.sync.run())
        mac.sync.run()
        assertEquals(listOf("Аптека", "Йога"), mac.titles())
    }

    @Test
    fun bothEditTheSameTaskAtOnceAndNeitherChangeIsLost() = runTest {
        val server = FakeTaktServer()
        val (iphone, mac) = pair(server, backgroundScope)
        iphone.add("Отчёт", "r"); iphone.sync.run(); mac.sync.run()
        // One ticks it done, the other moves it to 15:00 — before either synced.
        iphone.repo.update { d -> d.copy(events = d.events.map { it.copy(done = true) }) }
        mac.repo.update { d -> d.copy(events = d.events.map { it.copy(startMinute = 15 * 60) }) }
        iphone.sync.run(); mac.sync.run(); iphone.sync.run()
        for (p in listOf(iphone, mac)) {
            val e = p.repo.data.value.events.single()
            assertTrue(e.done); assertEquals(15 * 60, e.startMinute)
        }
    }

    @Test
    fun aWriteThatLosesTheRaceIsMergedAgainNotOverwritten() = runTest {
        val server = FakeTaktServer()
        val (iphone, mac) = pair(server, backgroundScope)
        iphone.add("Первое", "a"); iphone.sync.run(); mac.sync.run()
        mac.add("С Мака", "m")
        // Right before the iPhone writes, the Mac's sync lands on the server (between the iPhone's read and its write).
        iphone.add("С айфона", "i")
        var raced = false
        server.beforePut = {
            raced = true
            val macCopy = mac.repo.data.value
            server.writeAs(iphone.session.userId!!, CloudSync.FILE, app.takt.data.CalendarCodec.encode(app.takt.logic.CloudMerge.shared(macCopy)).encodeToByteArray())
        }
        assertIs<CloudSync.Outcome.Done>(iphone.sync.run())
        assertTrue(raced)
        assertEquals(listOf("Первое", "С Мака", "С айфона"), iphone.titles())
        mac.sync.run()
        assertEquals(listOf("Первое", "С Мака", "С айфона"), mac.titles())
    }

    @Test
    fun aDeletionReachesTheOtherDevice() = runTest {
        val server = FakeTaktServer()
        val (iphone, mac) = pair(server, backgroundScope)
        iphone.add("Кино", "k"); iphone.add("Обед", "o"); iphone.sync.run(); mac.sync.run()
        mac.repo.update { d -> d.copy(events = d.events.filter { it.id != "k" }) }
        mac.sync.run(); iphone.sync.run()
        assertEquals(listOf("Обед"), iphone.titles())
    }

    @Test
    fun aDeviceWithItsOwnOldCalendarJoinsWithoutLosingAnything() = runTest {
        val server = FakeTaktServer()
        val iphone = Phone(server, backgroundScope).also { it.repo.load() }
        val android = Phone(server, backgroundScope).also { it.repo.load() }
        iphone.add("Бег", "run"); android.add("Курсы", "course") // both used the app alone before
        iphone.session.createAccount("iPhone", "ios"); iphone.sync.run()
        android.session.join(iphone.session.pairCode(), "Pixel", "android"); android.sync.run(); iphone.sync.run()
        assertEquals(listOf("Бег", "Курсы"), iphone.titles())
        assertEquals(listOf("Бег", "Курсы"), android.titles())
    }

    @Test
    fun theSessionSurvivesARestartAndRenewsItself() = runTest {
        val server = FakeTaktServer()
        val (iphone, _) = pair(server, backgroundScope)
        iphone.add("Дело", "d"); iphone.sync.run()
        // The app is closed and opened again an hour and a half later: the same secure store, a new process.
        server.now += 5400
        val again = Phone(server, backgroundScope, iphone.secrets).also { it.repo.load() }
        assertTrue(again.session.signedIn)
        assertIs<CloudSync.Outcome.Done>(again.sync.run())
        assertTrue(server.requests.contains("POST /api/v1/auth/refresh"))
        assertEquals(listOf("Дело"), again.titles())
        // Tokens are in the secure store, never in the calendar.
        assertFalse(app.takt.data.CalendarCodec.encode(again.repo.data.value).contains("refresh"))
    }

    @Test
    fun aStolenRefreshTokenUsedTwiceSignsTheDeviceOut() = runTest {
        val server = FakeTaktServer()
        val (iphone, _) = pair(server, backgroundScope)
        val copy = MemorySecrets().also { it.map.putAll(iphone.secrets.map) }
        server.now += 4000
        assertNotNull(iphone.session.freshAccess())
        server.now += 600 // the thief comes later than a lost answer could
        val thief = ServerSession(server.http, copy, { server.now })
        assertNull(thief.freshAccess())
        // The real device notices on its next renewal and has to be connected again; its calendar stays.
        server.now += 4000
        iphone.add("Своё", "s")
        assertIs<CloudSync.Outcome.Failed>(iphone.sync.run())
        assertFalse(iphone.session.signedIn)
        assertEquals(listOf("Своё"), iphone.titles())
    }

    @Test
    fun removingADeviceStopsItsSyncButKeepsItsCalendar() = runTest {
        val server = FakeTaktServer()
        val (iphone, mac) = pair(server, backgroundScope)
        iphone.add("Общее", "x"); iphone.sync.run(); mac.sync.run()
        val devices = iphone.session.devices()
        assertEquals(2, devices.size)
        assertEquals(1, devices.count { it.current })
        iphone.session.removeDevice(devices.first { !it.current }.id)
        assertIs<CloudSync.Outcome.Failed>(mac.sync.run())
        assertFalse(mac.session.signedIn)
        assertEquals(listOf("Общее"), mac.titles())
    }

    @Test
    fun deletingTheAccountErasesTheServerCopyOnly() = runTest {
        val server = FakeTaktServer()
        val (iphone, mac) = pair(server, backgroundScope)
        iphone.add("Личное", "p"); iphone.sync.run()
        val user = iphone.session.userId!!
        iphone.session.deleteAccount()
        assertNull(server.fileOf(user, CloudSync.FILE))
        assertFalse(iphone.session.signedIn)
        assertFalse(mac.session.freshAccess(force = true) != null)
        assertEquals(listOf("Личное"), iphone.titles())
    }

    @Test
    fun aLostAnswerToATokenRenewalDoesNotLockTheDeviceOut() = runTest {
        val server = FakeTaktServer()
        val (iphone, _) = pair(server, backgroundScope)
        iphone.add("До", "a"); iphone.sync.run()
        server.now += 3600 // the access token ran out
        server.loseAnswerTo = "/api/v1/auth/refresh" // the server rotated the token, the app never heard
        assertIs<CloudSync.Outcome.Failed>(iphone.sync.run())
        assertTrue(iphone.session.signedIn)
        server.now += 30
        iphone.add("После", "b")
        assertIs<CloudSync.Outcome.Done>(iphone.sync.run())
        assertTrue(iphone.session.signedIn)
        // Much later the same old token again is a stolen copy: that one is still refused (checked in the server tests).
    }

    @Test
    fun aWrongCodeIsRefusedInWords() = runTest {
        val server = FakeTaktServer()
        val p = Phone(server, backgroundScope)
        val e = runCatching { p.session.join("12345678", "Mac", "macos") }.exceptionOrNull()
        assertIs<ServerError>(e)
        assertFalse(p.session.signedIn)
        assertIs<ServerError>(runCatching { p.session.join("123", "Mac", "macos") }.exceptionOrNull())
    }

    @Test
    fun noNetworkIsSaidAsSuch() = runTest {
        val server = FakeTaktServer().apply { offline = true }
        val e = runCatching { Phone(server, backgroundScope).session.createAccount("iPhone", "ios") }.exceptionOrNull()
        assertTrue(e is ServerError && e.offline)
    }

    @Test
    fun hardPhrasesGoToTheServerModelOnlyWhenAllowedAndAvailable() = runTest {
        val server = FakeTaktServer()
        val (iphone, _) = pair(server, backgroundScope)
        var allowed = false
        val model = ServerModel(iphone.session, server.post, { ServerConfig(server.aiAvailable, "ИИ Такта", 60, 50) }, { allowed })
        assertIs<app.takt.domain.contracts.Availability.Unavailable>(model.availability())
        allowed = true
        assertIs<app.takt.domain.contracts.Availability.Unavailable>(model.availability()) // the server has no AI yet
        server.aiAvailable = true
        assertIs<app.takt.domain.contracts.Availability.Available>(model.availability())
        val reply = model.answer("instructions", "завтра в 10 к врачу, потом в аптеку")
        assertTrue(reply.contains("\"action\""))
        assertEquals(1, server.aiCalls)
    }
}
