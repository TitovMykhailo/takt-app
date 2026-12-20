package app.takt.logic

import app.takt.Fixtures.today
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.model.CloudAi
import app.takt.platform.HttpPost
import app.takt.platform.HttpReply
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CloudModelTest {
    init { CloudModel.resetNetwork() }

    @Test
    fun noNetworkIsAskedOnceAMinute() = runTest {
        CloudModel.resetNetwork()
        var calls = 0
        val http = HttpPost { _, _, _, _ -> calls++; throw RuntimeException("offline") }
        val m = CloudModel(CloudAi(key = "k"), http)
        repeat(3) { kotlin.test.assertFailsWith<CloudError> { m.json("s", "p", 100) } }
        assertEquals(1, calls)
        CloudModel.resetNetwork()
    }
    private class FakeHttp(vararg replies: HttpReply) : HttpPost {
        val queue = ArrayDeque(replies.toList())
        val sent = mutableListOf<Triple<String, Map<String, String>, String>>()
        override suspend fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Long): HttpReply {
            sent += Triple(url, headers, body)
            return queue.removeFirst()
        }
    }

    private fun chat(content: String) = HttpReply(200, """{"choices":[{"message":{"role":"assistant","content":${kotlinx.serialization.json.JsonPrimitive(content)}}}]}""")
    private val monday = app.takt.domain.time.Days.shift(today, 3)
    private val answer = """{"action":"create","events":[{"title":"Бассейн","date":"$monday","start":"19:00","minutes":0,"color":"gray"}]}"""

    @Test
    fun sendsKeyAndModelToGroq() = runTest {
        val http = FakeHttp(chat("```json\n$answer\n```"))
        val m = CloudModel(CloudAi(key = " gsk_test "), http)
        assertEquals(answer, m.answer("instructions", "На выходных вечером бассейн"))
        val (url, headers, body) = http.sent.single()
        assertEquals("https://api.groq.com/openai/v1/chat/completions", url)
        assertEquals("Bearer gsk_test", headers["Authorization"])
        assertTrue("\"model\":\"openai/gpt-oss-120b\"" in body)
        assertTrue("json_object" in body)
    }

    @Test
    fun retriesWithoutJsonModeWhenRefused() = runTest {
        val http = FakeHttp(HttpReply(400, """{"error":{"message":"response_format is not supported"}}"""), chat("Вот: $answer"))
        assertEquals(answer, CloudModel(CloudAi(provider = "openrouter", key = "k"), http).answer("i", "p"))
        assertTrue("json_object" !in http.sent[1].third)
    }

    @Test
    fun readableErrors() = runTest {
        for ((code, word) in listOf(401 to "Ключ", 429 to "лимит", 404 to "модель", 500 to "500")) {
            val e = assertFailsWith<CloudError> { CloudModel(CloudAi(key = "k"), FakeHttp(HttpReply(code, "{}"))).answer("i", "p") }
            assertTrue(word in e.message!!, "$code: ${e.message}")
        }
    }

    @Test
    fun availability() {
        assertIs<Availability.Unavailable>(CloudModel(CloudAi(), FakeHttp()).availability())
        assertIs<Availability.Unavailable>(CloudModel(CloudAi(key = "k", enabled = false), FakeHttp()).availability())
        assertIs<Availability.Unavailable>(CloudModel(CloudAi(provider = "custom", key = "k", url = "http://x", model = "m"), FakeHttp()).availability())
        assertIs<Availability.Available>(CloudModel(CloudAi(provider = "custom", key = "k", url = "https://x/v1/chat/completions", model = "m"), FakeHttp()).availability())
    }

    @Test
    fun cloudIsThirdLayer() = runTest {
        val http = FakeHttp(chat(answer))
        val cloud = CloudModel(CloudAi(key = "k"), http)
        val layered = LayeredInterpreter(LocalCommandInterpreter(), { listOf(cloud) }, { true })
        val req = InterpretRequest("На выходных вечером бассейн", today = today, selectedDay = today, timeZone = "Europe/Berlin", defaultDurationMin = 30)
        val r = layered.interpret(req)
        assertEquals("Groq", r.source)
        assertEquals(monday, r.drafts.single().date)
        // A plain phrase never leaves the device.
        layered.interpret(req.copy(phrase = "Завтра в 9 зарядка"))
        assertEquals(1, http.sent.size)
    }

    @Test
    fun cloudFailureIsReportedAndRulesUsed() = runTest {
        val layered = LayeredInterpreter(LocalCommandInterpreter(), { listOf(CloudModel(CloudAi(key = "k"), FakeHttp(HttpReply(429, "")))) }, { true })
        val r = layered.interpret(InterpretRequest("На выходных бассейн", today = today, selectedDay = today, timeZone = "Europe/Berlin", defaultDurationMin = 30))
        assertEquals(null, r.source)
        assertTrue(layered.lastProblem!!.contains("лимит"))
    }
}
