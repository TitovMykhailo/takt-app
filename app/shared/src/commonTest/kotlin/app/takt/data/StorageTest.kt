package app.takt.data

import app.takt.Fixtures
import app.takt.domain.model.CalendarData
import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class StorageTest {
    private fun repo(doc: MemoryDocumentStore = MemoryDocumentStore(), blobs: MemoryBlobStore = MemoryBlobStore()): CalendarRepository {
        var n = 0
        return CalendarRepository(PlatformStorage(doc, blobs, "test"), { "Europe/Berlin" }, { "new${++n}" })
    }

    @Test
    fun roundTripKeepsEverything() {
        val data = CalendarData(events = Fixtures.demoDay())
        val back = CalendarCodec.decode(CalendarCodec.encode(data)) { "x" }
        assertEquals(data, back.data)
        assertEquals(null, back.migratedFrom)
        assertTrue(CalendarCodec.encode(data).contains("\"version\":1"))
    }

    @Test
    fun prototypeBadgeBecomesOneDecal() {
        val legacy = """{"name":"Саша","duration":45,"started":true,"stickers":[],
            "items":[{"id":"a","title":"Йога","day":"2026-12-18","start":1110,"dur":60,"color":"pink","sym":"leaf","done":false,
            "note":"","files":[{"url":"https://example.org/"},{"name":"x.png"}],"badge":"star","pos":70,"posY":20},
            {"id":"b","title":"Без времени","day":"2026-12-18","start":null,"dur":20,"color":"nope","sym":"bag","done":true,"note":"n","files":[],
            "decals":[{"id":"d1","k":"heart","x":150,"y":-3,"s":3,"r":30},{"id":"d2","k":"unknown","x":1,"y":1}]}]}"""
        val d = CalendarCodec.decode(legacy) { "gen" }
        assertEquals(0, d.migratedFrom)
        assertEquals("Саша", d.data.settings.name)
        assertEquals(45, d.data.settings.defaultDurationMin)
        val (a, b) = d.data.events
        assertEquals(listOf(app.takt.domain.model.Decal("d0", "star", 70.0, 20.0, 1.0, -9)), a.decals)
        assertEquals(EventColor.Pink, a.color)
        assertEquals(EventSymbol.Leaf, a.symbol)
        assertEquals(1, a.attachments.size, "links survive, browser File objects cannot")
        assertEquals(null, b.startMinute)
        assertEquals(EventColor.Gray, b.color)
        assertEquals(1, b.decals.size)
        assertEquals(100.0, b.decals[0].x)
        assertEquals(0.0, b.decals[0].y)
        assertEquals(2.0, b.decals[0].s)
        assertEquals(LocalDate(2026, 12, 18), b.date)
    }

    @Test
    fun dataUrlStickerMovesToBlobStore() = runTest {
        val png = "data:image/png;base64,iVBORw0KGgo="
        val doc = MemoryDocumentStore("""{"name":"","duration":30,"started":true,"stickers":["$png"],
            "items":[{"id":"a","title":"T","day":"2026-12-18","start":600,"dur":30,"color":"gray","sym":"book","decals":[{"id":"d","k":"$png","x":10,"y":10,"s":1,"r":0}]}]}""")
        val blobs = MemoryBlobStore()
        val r = repo(doc, blobs)
        r.load()
        val ev = r.data.value.events.single()
        assertEquals("img:new1", ev.decals.single().k)
        assertEquals("new1", r.data.value.stickers.single().blobId)
        assertEquals(setOf("new1"), blobs.ids())
        assertEquals("Europe/Berlin", ev.timeZone)
        assertTrue(doc.text!!.startsWith("{\"version\":1"), "migrated document is written back")
    }

    @Test
    fun transactionAndUndo() = runTest {
        val doc = MemoryDocumentStore()
        val r = repo(doc)
        r.load()
        assertIs<LoadState.Ready>(r.state.value)
        val snap = r.update { it.copy(events = Fixtures.demoDay()) }
        assertEquals(8, r.data.value.events.size)
        assertEquals(1, doc.writes)
        r.restore(snap)
        assertEquals(0, r.data.value.events.size)
        assertEquals(2, doc.writes)
        r.update { it }
        assertEquals(2, doc.writes, "no-op changes are not written")
    }

    @Test
    fun failedWriteKeepsMemoryAndReports() = runTest {
        val doc = MemoryDocumentStore(failWrites = true)
        val r = repo(doc)
        r.load()
        val errors = mutableListOf<String>()
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { r.saveErrors.collect { errors += it } }
        r.update { it.copy(events = Fixtures.demoDay()) }
        assertEquals(8, r.data.value.events.size)
        assertEquals(1, errors.size)
    }

    @Test
    fun unreadableDocumentFallsBackToMemory() = runTest {
        val r = repo(MemoryDocumentStore("not json"))
        r.load()
        assertIs<LoadState.Failed>(r.state.value)
    }

    @Test
    fun unusedFilesAreSweptAtStart() = runTest {
        val blobs = MemoryBlobStore()
        val doc = MemoryDocumentStore()
        val first = CalendarRepository(PlatformStorage(doc, blobs, "тест"), { "Europe/Berlin" }, Fixtures::id)
        first.load()
        blobs.put("kept", byteArrayOf(1)); blobs.put("sticker", byteArrayOf(2)); blobs.put("orphan", byteArrayOf(3))
        first.update {
            it.copy(
                events = listOf(Fixtures.event("Фото", 600).copy(attachments = listOf(app.takt.domain.model.Attachment.File("kept", "a.jpg", "image/jpeg", 1)))),
                stickers = listOf(app.takt.domain.model.CustomSticker("sticker", 10, 10)),
            )
        }
        CalendarRepository(PlatformStorage(doc, blobs, "тест"), { "Europe/Berlin" }, Fixtures::id).load()
        assertEquals(setOf("kept", "sticker"), blobs.ids())
    }

    @Test
    fun newerVersionIsRefused() {
        assertFailsWith<IllegalArgumentException> { CalendarCodec.decode("""{"version":99,"data":{}}""") { "x" } }
    }

    @Test
    fun onlyWebLinks() {
        assertTrue(CalendarCodec.isWebUrl("https://example.org/a"))
        assertTrue(CalendarCodec.isWebUrl("http://x.ru"))
        assertTrue(!CalendarCodec.isWebUrl("javascript:alert(1)"))
        assertTrue(!CalendarCodec.isWebUrl("file:///etc/passwd"))
        assertTrue(!CalendarCodec.isWebUrl("https://"))
    }
}
