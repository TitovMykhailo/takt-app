package app.takt.logic

import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.JsonModel
import app.takt.domain.contracts.LanguageModel
import app.takt.domain.contracts.PhoneAi
import app.takt.domain.contracts.PhoneAiState
import app.takt.domain.text.tr

/** The phone model as layer 2 of the phrase parser and as the writer of meeting takeaways. */
class PhoneModel(private val ai: PhoneAi) : LanguageModel, JsonModel {
    override val name: String = ai.name
    override val onDevice: Boolean = true

    override fun availability(): Availability =
        if (ai.state() is PhoneAiState.Ready) Availability.Available else Availability.Unavailable(tr("Модель ещё не скачана"))

    override suspend fun answer(instructions: String, prompt: String): String =
        json(instructions + "\n\n" + CloudModel.SCHEMA, prompt, 600)

    override suspend fun json(system: String, prompt: String, maxTokens: Int): String =
        ai.complete(system, fit(prompt), maxTokens, json = true)

    companion object {
        /** A small model has a small window: a long text keeps its beginning and its end. */
        const val MAX_CHARS = 9000

        fun fit(text: String): String =
            if (text.length <= MAX_CHARS) text
            else text.take(MAX_CHARS / 2) + "\n…\n" + text.takeLast(MAX_CHARS / 2)
    }
}
