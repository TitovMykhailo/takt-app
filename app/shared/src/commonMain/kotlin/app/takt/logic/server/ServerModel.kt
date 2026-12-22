package app.takt.logic.server

import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.JsonModel
import app.takt.domain.contracts.LanguageModel
import app.takt.domain.model.CloudAi
import app.takt.domain.text.tr
import app.takt.logic.CloudError
import app.takt.logic.CloudModel
import app.takt.platform.HttpPost

/**
 * The AI of Takt on the Takt server: no key and no download for the person. The server chooses the provider and
 * the model (Azure OpenAI, OpenAI…) and keeps the limits; the app only asks it for phrases the rules are unsure
 * about ([app.takt.logic.LayeredInterpreter]), and the answer goes through the same validator as any model's.
 * When the server or its model is not there, the rules on the device answer alone.
 */
class ServerModel(
    private val session: ServerSession,
    private val http: HttpPost,
    /** The server's own answer to «is there an AI» (GET /config), and the label it gives it. */
    private val config: () -> ServerConfig?,
    /** The person allowed hard phrases to go to the server. */
    private val allowed: () -> Boolean,
    private val timeoutMs: Long = 25_000,
) : LanguageModel, JsonModel {
    override val name: String get() = config()?.aiLabel ?: tr("ИИ Такта")
    override val onDevice: Boolean = false

    override fun availability(): Availability = when {
        !session.signedIn -> Availability.Unavailable(tr("Включи синхронизацию, чтобы пользоваться ИИ Такта."))
        !allowed() -> Availability.Unavailable(tr("ИИ Такта выключен."))
        // The server's test provider (load tests) answers nothing useful: people's phrases stay with the rules then.
        config()?.let { it.aiAvailable && it.aiReal } != true -> Availability.Unavailable(tr("ИИ Такта сейчас не подключён на сервере."))
        else -> Availability.Available
    }

    override suspend fun answer(instructions: String, prompt: String): String = model().answer(instructions, prompt)

    override suspend fun json(system: String, prompt: String, maxTokens: Int): String = model().json(system, prompt, maxTokens)

    private suspend fun model(): CloudModel {
        val token = try {
            session.freshAccess()
        } catch (e: ServerError) {
            throw CloudError(e.message ?: tr("Нет связи с сервером Такта."))
        } ?: throw CloudError(tr("Это устройство отключено от аккаунта."))
        // The server speaks the same chat shape as any OpenAI-compatible service; the access token is the key.
        return CloudModel(CloudAi(provider = "custom", key = token, model = "takt", url = session.baseUrl + "/api/v1/ai/chat"), http, timeoutMs)
    }
}
