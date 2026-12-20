package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.event
import app.takt.data.CalendarRepository
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectTest {
    @Test
    fun inviteLinksCarryUtcTimes() {
        // 19:00–20:30 in Berlin (UTC+1 in December) is 18:00–19:30 UTC.
        val e = event("Скалодром, с Лизой", 19 * 60, 90).copy(note = "Взять обувь")
        val msg = Invite.build(e, Fixtures.clock().now())
        assertTrue(msg.text.contains("dates=20261218T180000Z/20261218T193000Z"), msg.text)
        assertTrue(msg.text.contains("text=%D0%A1%D0%BA%D0%B0%D0%BB%D0%BE%D0%B4%D1%80%D0%BE%D0%BC%2C"))
        assertTrue(msg.text.contains("startdt=2026-12-18T18%3A00%3A00Z"))
        assertTrue(msg.ics.contains("DTSTART:20261218T180000Z"))
        assertTrue(msg.ics.contains("SUMMARY:Скалодром\\, с Лизой"))
        assertEquals("Скалодром с Лизой.ics", msg.fileName)
        // An event without time becomes an all-day one.
        val flex = Invite.build(event("Аптека", null), Fixtures.clock().now())
        assertTrue(flex.text.contains("dates=20261218/20261219"))
        assertTrue(flex.ics.contains("DTSTART;VALUE=DATE:20261218"))
    }

    @Test
    fun mcpConnectorReadsAndAdds() = runBlocking {
        val doc = MemoryDocumentStore()
        val storage = PlatformStorage(doc, MemoryBlobStore(), "тест")
        val clock = Fixtures.clock(8, 0)
        val repo = CalendarRepository(storage, { clock.timeZone().id }, Fixtures::id)
        repo.load()
        repo.update { it.copy(events = listOf(event("Йога", 9 * 60))) }
        val mcp = TaktMcp(repo, clock, Fixtures::id)
        val json = Json

        val init = json.parseToJsonElement(mcp.handle("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}""")!!).jsonObject
        assertEquals("takt", init["result"]!!.jsonObject["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertNull(mcp.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
        val tools = json.parseToJsonElement(mcp.handle("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")!!).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(listOf("takt_plan", "takt_add", "takt_done"), tools.map { it.jsonObject["name"]!!.jsonPrimitive.content })

        fun text(reply: String) = json.parseToJsonElement(reply).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        val added = text(mcp.handle("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"takt_add","arguments":{"title":"Звонок маме","date":"2026-12-18","start":"09:15","duration_min":30,"color":"pink"}}}""")!!)
        assertTrue(added.startsWith("Добавлено: Звонок маме, 18 декабря, 09:15–09:45"), added)
        assertTrue(added.contains("Пересекается с «Йога»"))
        assertTrue(doc.text!!.contains("Звонок маме"))

        val plan = text(mcp.handle("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"takt_plan","arguments":{}}}""")!!)
        assertEquals("Сегодня, 18 декабря:\n• 09:00–09:30 Йога\n• 09:15–09:45 Звонок маме", plan)

        val done = text(mcp.handle("""{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"takt_done","arguments":{"title":"йога"}}}""")!!)
        assertEquals("Готово: Йога.", done)

        val bad = json.parseToJsonElement(mcp.handle("""{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"takt_add","arguments":{"title":"X","date":"завтра"}}}""")!!).jsonObject["result"]!!.jsonObject
        assertEquals("true", bad["isError"]!!.jsonPrimitive.content)
        assertTrue(json.parseToJsonElement(mcp.handle("""{"jsonrpc":"2.0","id":7,"method":"nope"}""")!!).jsonObject.containsKey("error"))
    }
}
