package app.takt.logic

import app.takt.Fixtures
import app.takt.data.CalendarRepository
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import app.takt.domain.contracts.CloudDrive
import app.takt.domain.model.Attachment
import app.takt.domain.model.CalendarData
import app.takt.domain.model.DayPage
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CloudSyncTest {
    private val a = Fixtures.event("Йога", 8 * 60, id = "a")
    private val b = Fixtures.event("Обед", 13 * 60, id = "b")

    @Test
    fun eachSideKeepsItsOwnChanges() {
        val base = CalendarData(events = listOf(a, b))
        val local = base.copy(events = listOf(a.copy(title = "Йога утром"), b))
        val remote = base.copy(events = listOf(a, b.copy(startMinute = 14 * 60)) + Fixtures.event("Кино", 20 * 60, id = "c"))
        val m = CloudMerge.merge(base, local, remote)
        assertEquals(listOf("Йога утром", "Обед", "Кино"), m.events.map { it.title })
        assertEquals(14 * 60, m.events[1].startMinute)
    }

    @Test
    fun deletionsCarryOverButAnEditWins() {
        val base = CalendarData(events = listOf(a, b))
        // Deleted there, untouched here: gone.
        assertEquals(listOf("a"), CloudMerge.merge(base, base, base.copy(events = listOf(a))).events.map { it.id })
        // Deleted here, edited there: the edit stays.
        assertEquals(listOf("b"), CloudMerge.merge(base, base.copy(events = listOf(b)), base.copy(events = listOf(a.copy(note = "!"), b))).events.map { it.id }.filter { it == "b" })
        assertEquals(2, CloudMerge.merge(base, base.copy(events = listOf(b)), base.copy(events = listOf(a.copy(note = "!"), b))).events.size)
        // The first sync deletes nothing.
        assertEquals(2, CloudMerge.merge(null, CalendarData(events = listOf(a)), CalendarData(events = listOf(b))).events.size)
    }

    @Test
    fun deviceSettingsStayOnTheDevice() {
        val local = CalendarData(settings = app.takt.domain.model.UserSettings(lockApp = true, name = "Аня"))
        val remote = CalendarData(settings = app.takt.domain.model.UserSettings(lockApp = false, name = "Аня", tikUnlocked = listOf("hat")))
        val m = CloudMerge.merge(local, local, remote)
        assertTrue(m.settings.lockApp)
        assertEquals(listOf("hat"), m.settings.tikUnlocked)
    }

    private class FakeDrive : CloudDrive {
        val files = mutableMapOf<String, ByteArray>()
        var writes = 0
        override fun unavailableReason(): String? = null
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, bytes: ByteArray): Boolean { files[name] = bytes; writes++; return true }
        override suspend fun names(): Set<String>? = files.keys.toSet()
        override fun listenChanges(onCloudChange: () -> Unit) {}
    }

    private suspend fun device(): CalendarRepository {
        var n = 0
        return CalendarRepository(PlatformStorage(MemoryDocumentStore(), MemoryBlobStore(), "тест"), { "Europe/Berlin" }, { "id${++n}" }).also { it.load() }
    }

    @Test
    fun twoDevicesMeetInTheCloudWithFilesAndStopWriting() = runTest {
        val drive = FakeDrive()
        val phone = device()
        val ipad = device()
        phone.blobs.put("photo", byteArrayOf(1, 2, 3))
        phone.update { it.copy(events = listOf(a.copy(attachments = listOf(Attachment.File("photo", "p.jpg", "image/jpeg", 3))))) }
        ipad.update { it.copy(pages = listOf(DayPage(Fixtures.today, text = "Заметка с iPad"))) }
        val p = CloudSync(phone, drive) { "x" }
        val i = CloudSync(ipad, drive) { "y" }
        p.run(); i.run(); p.run()
        assertEquals(listOf("a"), ipad.data.value.events.map { it.id })
        assertEquals(listOf("Заметка с iPad"), phone.data.value.pages.map { it.text })
        assertEquals(listOf<Byte>(1, 2, 3), ipad.blobs.get("photo")?.toList())
        // Agreed: another round writes nothing.
        val before = drive.writes
        i.run(); p.run()
        assertEquals(before, drive.writes)
        // A deletion on the iPad reaches the phone.
        ipad.update { it.copy(pages = emptyList()) }
        i.run(); p.run()
        assertTrue(phone.data.value.pages.isEmpty())
    }

    @Test
    fun aFileTheCloudCannotGiveIsNeverWrittenOver() = runTest {
        val drive = object : CloudDrive {
            var wrote = false
            override fun unavailableReason(): String? = null
            override suspend fun read(name: String): ByteArray? = null
            override suspend fun write(name: String, bytes: ByteArray): Boolean { wrote = true; return true }
            override suspend fun names(): Set<String>? = setOf(CloudSync.FILE)
            override fun listenChanges(onCloudChange: () -> Unit) {}
        }
        val ipad = device()
        ipad.update { it.copy(events = listOf(a)) }
        assertEquals(CloudSync.Outcome.Failed, CloudSync(ipad, drive) { "z" }.run())
        assertTrue(!drive.wrote)
    }
}
