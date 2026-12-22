package app.takt.logic.server

import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.InterpretRequest
import app.takt.logic.CloudError
import app.takt.logic.LayeredInterpreter
import app.takt.logic.LocalCommandInterpreter
import app.takt.platform.HttpPost
import app.takt.platform.platformHttp
import app.takt.platform.platformHttpCall
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The AI of Takt end to end: the app's interpreter and ServerModel, the real server over HTTPS, its limits and its
 * provider. Runs only with TAKT_LIVE_URL and only while the server's test provider (mock) is on, so it costs nothing.
 */
class ServerAiLiveTest {
    private val url = System.getenv("TAKT_LIVE_URL")

    @Test
    fun hardPhrasesGoToTheServerSimpleOnesNeverDo() = runBlocking {
        if (url.isNullOrBlank()) return@runBlocking
        val session = ServerSession(platformHttpCall, MemorySecrets(), { System.currentTimeMillis() / 1000 }, url)
        session.createAccount("check AI", "test")
        try {
            val config = session.config()
            if (!config.aiAvailable || config.aiReal) {
                println("server AI is not the test provider; skipped so that no real model is billed"); return@runBlocking
            }
            var sent = 0
            val http = HttpPost { u, h, b, t -> sent++; platformHttp.post(u, h, b, t) }
            // The app leaves the test provider alone (aiReal = false); this check opts in on purpose.
            val model = ServerModel(session, http, { config.copy(aiReal = true) }, { true })
            assertIs<Availability.Available>(model.availability())
            val layered = LayeredInterpreter(LocalCommandInterpreter(), { listOf(model) }, { true })
            val today = LocalDate(2026, 12, 22)
            fun req(p: String) = InterpretRequest(p, today = today, selectedDay = today, timeZone = "Europe/Vienna", defaultDurationMin = 30)

            val simple = layered.interpret(req("Завтра в 9 зарядка"))
            assertEquals(0, sent, "a phrase the rules are sure about never leaves the device")
            assertEquals("Зарядка", simple.drafts.single().title)

            val hard = layered.interpret(req("Через месяц вечером бассейн"))
            assertEquals(1, sent, "an unsure phrase is asked of the server once")
            assertEquals(null, layered.lastProblem)
            assertTrue(hard.drafts.isNotEmpty(), "the rules' answer stays when the model has nothing better")

            // The per-minute limit (10) answers in words for the person, and the app shows them.
            var refused: String? = null
            repeat(12) {
                if (refused == null) try { model.json("s", "Через месяц бассейн", 50) } catch (e: CloudError) { refused = e.message }
            }
            assertTrue(refused?.contains("Подожди минуту") == true, "got: $refused")
        } finally {
            session.deleteAccount()
        }
    }
}
