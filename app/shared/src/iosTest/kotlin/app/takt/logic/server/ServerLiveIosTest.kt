package app.takt.logic.server

import app.takt.Fixtures
import app.takt.data.CalendarRepository
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import app.takt.logic.CloudSync
import app.takt.platform.HttpCall
import app.takt.platform.platformHttpCall
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The app's own sync code (the same on every platform) against the real Takt server over HTTPS, with the iOS
 * HTTP client (NSURLSession, as in the iPhone app), in the iOS simulator. Runs only when TAKT_LIVE_URL is set
 * and deletes them. It is not the iPhone app: the iOS build is checked in CI and by hand (IPHONE_CLOUD_CHECKLIST.md).
 */
@OptIn(ExperimentalForeignApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
class ServerLiveIosTest {
    private val url = platform.posix.getenv("TAKT_LIVE_URL")?.toKString()
    private var n = 0

    private inner class Device(name: String) {
        var offline = false
        val http = HttpCall { m, u, h, b, t -> if (offline) error("offline") else platformHttpCall.call(m, u, h, b, t) }
        val repo = CalendarRepository(PlatformStorage(MemoryDocumentStore(), MemoryBlobStore(), name), { "Europe/Vienna" }, { "id${++n}" })
        val session = ServerSession(http, MemorySecrets(), { kotlin.time.Clock.System.now().epochSeconds }, url!!)
        val sync = CloudSync(repo, ServerDrive(session, kotlinx.coroutines.GlobalScope), CalendarRepository.SERVER_BASE_BLOB) { app.takt.ui.screens.newId() }
        fun titles() = repo.data.value.events.map { it.title }.sorted()
    }

    @Test
    fun twoDevicesThroughTheRealServer() = runBlocking {
        if (url.isNullOrBlank()) return@runBlocking
        // The simulator's test process may verify no certificate at all (even apple.com): then nothing here is about Takt.
        val reference = runCatching { platformHttpCall.call("GET", "https://www.apple.com/", emptyMap(), null, 20_000).status }.getOrNull()
        if (reference == null) { println("TLS does not work in this simulator process (apple.com fails too); skipped"); return@runBlocking }
        try {
            scenario()
        } catch (e: ServerError) {
            // Kotlin/Native shows no message in the report: say what the server or NSURLSession answered.
            throw AssertionError("ServerError «${e.message}» status=${e.status} offline=${e.offline} cause=${e.cause?.message}", e)
        }
    }

    private suspend fun scenario() {
        val iphone = Device("iPhone"); val mac = Device("Mac"); val stranger = Device("Stranger")
        iphone.repo.load(); mac.repo.load(); stranger.repo.load()
        try {
            // Old local data on both, as after an update of the app.
            iphone.repo.update { it.copy(events = listOf(Fixtures.event("Стоматолог", 10 * 60, id = "live-1"))) }
            mac.repo.update { it.copy(events = listOf(Fixtures.event("Отчёт", 14 * 60, id = "live-2"))) }
            iphone.session.createAccount("live iPhone", "ios")
            assertIs<CloudSync.Outcome.Done>(iphone.sync.run())
            mac.session.join(iphone.session.pairCode(), "live Mac", "macos")
            assertIs<CloudSync.Outcome.Done>(mac.sync.run())
            assertIs<CloudSync.Outcome.Done>(iphone.sync.run())
            assertEquals(listOf("Отчёт", "Стоматолог"), iphone.titles())
            assertEquals(listOf("Отчёт", "Стоматолог"), mac.titles())

            // Both edit the same task before syncing: one ticks it, the other moves it.
            iphone.repo.update { d -> d.copy(events = d.events.map { if (it.id == "live-1") it.copy(done = true) else it }) }
            mac.repo.update { d -> d.copy(events = d.events.map { if (it.id == "live-1") it.copy(startMinute = 11 * 60) else it }) }
            iphone.sync.run(); mac.sync.run(); iphone.sync.run()
            for (d in listOf(iphone, mac)) {
                val e = d.repo.data.value.events.first { it.id == "live-1" }
                assertTrue(e.done); assertEquals(11 * 60, e.startMinute)
            }

            // Offline on the Mac: the change waits and leaves when the network returns.
            mac.offline = true
            mac.repo.update { it.copy(events = it.events + Fixtures.event("Аптека", 18 * 60, id = "live-3")) }
            assertIs<CloudSync.Outcome.Failed>(mac.sync.run())
            mac.offline = false
            assertIs<CloudSync.Outcome.Done>(mac.sync.run())
            iphone.sync.run()
            assertEquals(listOf("Аптека", "Отчёт", "Стоматолог"), iphone.titles())

            // A deletion reaches the other device; nothing doubles.
            iphone.repo.update { d -> d.copy(events = d.events.filter { it.id != "live-2" }) }
            iphone.sync.run(); mac.sync.run(); mac.sync.run(); iphone.sync.run()
            assertEquals(listOf("Аптека", "Стоматолог"), mac.titles())
            assertEquals(2, iphone.repo.data.value.events.size)

            // Another person sees nothing of it.
            stranger.session.createAccount("live stranger", "web")
            assertIs<CloudSync.Outcome.Done>(stranger.sync.run())
            assertEquals(emptyList(), stranger.titles())

            // Signing the Mac out from the iPhone stops its sync; its calendar stays.
            val devices = iphone.session.devices()
            assertEquals(2, devices.size)
            iphone.session.removeDevice(devices.first { !it.current }.id)
            assertIs<CloudSync.Outcome.Failed>(mac.sync.run())
            assertFalse(mac.session.signedIn)
            assertEquals(listOf("Аптека", "Стоматолог"), mac.titles())
        } finally {
            runCatching { iphone.session.deleteAccount() }
            runCatching { stranger.session.deleteAccount() }
        }
        assertFalse(iphone.session.signedIn)
    }
}
