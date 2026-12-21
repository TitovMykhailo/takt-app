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
import app.takt.domain.model.Person
import app.takt.domain.model.SyncLink
import app.takt.domain.model.UserSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Sync and backup must never lose what a person wrote. */
class SyncSafetyTest {
    private val a = Fixtures.event("Йога", 8 * 60, id = "a")

    @Test
    fun bothDevicesEditTheSameTaskAndBothChangesStay() {
        val base = CalendarData(events = listOf(a))
        val phone = base.copy(events = listOf(a.copy(done = true)))
        val ipad = base.copy(events = listOf(a.copy(startMinute = 15 * 60, note = "взять коврик")))
        val m = CloudMerge.merge(base, phone, ipad).events.single()
        assertTrue(m.done)
        assertEquals(15 * 60, m.startMinute)
        assertEquals("взять коврик", m.note)
    }

    @Test
    fun theSameFieldChangedOnBothSidesKeepsThisDevice() {
        val base = CalendarData(events = listOf(a))
        val m = CloudMerge.merge(base, base.copy(events = listOf(a.copy(title = "Йога дома"))), base.copy(events = listOf(a.copy(title = "Йога в зале"))))
        assertEquals("Йога дома", m.events.single().title)
    }

    @Test
    fun fieldMergeWorksForPeopleAndPages() {
        val p = Person("p", "Аня")
        val page = DayPage(Fixtures.today, text = "утро")
        val base = CalendarData(people = listOf(p), pages = listOf(page))
        val l = base.copy(people = listOf(p.copy(name = "Анна")), pages = listOf(page.copy(text = "утро, кофе")))
        val r = base.copy(people = listOf(p.copy(color = app.takt.domain.model.EventColor.Lime)), pages = listOf(page))
        val m = CloudMerge.merge(base, l, r)
        assertEquals("Анна", m.people.single().name)
        assertEquals(app.takt.domain.model.EventColor.Lime, m.people.single().color)
        assertEquals("утро, кофе", m.pages.single().text)
    }

    /** A cloud where another device writes right after this one reads, once. */
    private class RacyDrive(val other: () -> ByteArray) : CloudDrive {
        val files = mutableMapOf<String, ByteArray>()
        var raced = false
        override fun unavailableReason(): String? = null
        override suspend fun read(name: String): ByteArray? {
            val v = files[name]
            if (name == CloudSync.FILE && !raced && v != null) { raced = true; files[name] = other() }
            return v
        }
        override suspend fun write(name: String, bytes: ByteArray): Boolean { files[name] = bytes; return true }
        override suspend fun names(): Set<String>? = files.keys.toSet()
        override fun listenChanges(onCloudChange: () -> Unit) {}
    }

    private suspend fun device(): CalendarRepository {
        var n = 0
        return CalendarRepository(PlatformStorage(MemoryDocumentStore(), MemoryBlobStore(), "тест"), { "Europe/Berlin" }, { "id${++n}" }).also { it.load() }
    }

    @Test
    fun aWriteByAnotherDeviceDuringSyncIsNotLost() = runTest {
        val b = Fixtures.event("Кино", 20 * 60, id = "b")
        val c = Fixtures.event("Врач", 11 * 60, id = "c")
        val start = CloudMerge.shared(CalendarData(events = listOf(a)))
        val theirs = app.takt.data.CalendarCodec.encode(CloudMerge.shared(CalendarData(events = listOf(a, c)))).encodeToByteArray()
        val drive = RacyDrive { theirs }
        drive.files[CloudSync.FILE] = app.takt.data.CalendarCodec.encode(start).encodeToByteArray()
        val phone = device()
        phone.update { it.copy(events = listOf(a)) }
        phone.blobs.put(CalendarRepository.BASE_BLOB, app.takt.data.CalendarCodec.encode(start).encodeToByteArray())
        phone.update { it.copy(events = it.events + b) }
        val out = CloudSync(phone, drive) { "x" }.run()
        assertTrue(out is CloudSync.Outcome.Done, "$out")
        val inCloud = app.takt.data.CalendarCodec.decode(drive.files.getValue(CloudSync.FILE).decodeToString()) { "x" }.data
        assertEquals(setOf("a", "b", "c"), inCloud.events.map { it.id }.toSet())
        assertEquals(setOf("a", "b", "c"), phone.data.value.events.map { it.id }.toSet())
    }

    @Test
    fun aBackupRestoresEverythingWithFiles() {
        val data = CalendarData(
            events = listOf(a.copy(attachments = listOf(Attachment.File("f1", "p.jpg", "image/jpeg", 3)))),
            pages = listOf(DayPage(Fixtures.today, text = "Заметка")),
            people = listOf(Person("p", "Аня")),
            settings = UserSettings(name = "Оля", lockApp = true),
        )
        val text = Backup.encode(data, mapOf("f1" to byteArrayOf(7, 8, 9)), "2026-12-21T10:00")
        val r = Backup.decode(text) { "x" }
        assertEquals(data.events, r.data.events)
        assertEquals(data.pages, r.data.pages)
        assertEquals(data.people, r.data.people)
        assertEquals(listOf<Byte>(7, 8, 9), r.files.getValue("f1").toList())
        assertEquals(0, r.missingFiles)
        // Restoring on another phone keeps that phone's own lock setting and its calendar link.
        val other = CalendarData(settings = UserSettings(lockApp = false), syncCalendar = "cal", syncLinks = listOf(SyncLink("a", "s", "", ""), SyncLink("gone", "s2", "", "")))
        val applied = Backup.applyTo(other, r.data)
        assertEquals(false, applied.settings.lockApp)
        assertEquals("Оля", applied.settings.name)
        assertEquals("cal", applied.syncCalendar)
        assertEquals(listOf("a"), applied.syncLinks.map { it.taktId })
    }

    @Test
    fun aDamagedOrForeignFileIsRefused() {
        assertFailsWith<IllegalArgumentException> { Backup.decode("{не json", { "x" }) }
        assertFailsWith<IllegalArgumentException> { Backup.decode("""{"format":"other"}""", { "x" }) }
        assertFailsWith<IllegalArgumentException> { Backup.decode("""{"format":"takt-backup","version":99,"calendar":{}}""", { "x" }) }
        val noFiles = Backup.encode(CalendarData(events = listOf(a.copy(attachments = listOf(Attachment.File("f1", "p.jpg", "image/jpeg", 3))))), emptyMap(), "t")
        assertEquals(1, Backup.decode(noFiles) { "x" }.missingFiles)
    }
}
