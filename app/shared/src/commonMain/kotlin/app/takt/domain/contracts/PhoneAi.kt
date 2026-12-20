package app.takt.domain.contracts

/**
 * An open model that runs on the phone itself (llama.cpp on iPhone). Unlike Apple's model it reads Russian and
 * Ukrainian. It is downloaded once (about a gigabyte), then works without the internet and sends nothing anywhere.
 * Phones with little memory (older iPhones) report [PhoneAiState.Unsupported] and keep the rules.
 */
interface PhoneAi {
    /** Shown to people, e.g. «Qwen 2.5». */
    val name: String
    /** Download size, for the button. */
    val megabytes: Int
    fun state(): PhoneAiState
    /** Starts the download; [onProgress] gets 0..1, [onDone] an error text or null when the model is ready. */
    fun download(onProgress: (Float) -> Unit, onDone: (String?) -> Unit)
    fun cancel()
    fun remove()
    /** One answer; with [json] the model can only write a JSON object. Throws when the model fails. */
    suspend fun complete(system: String, prompt: String, maxTokens: Int, json: Boolean): String
}

sealed interface PhoneAiState {
    data class Unsupported(val reason: String) : PhoneAiState
    data object Missing : PhoneAiState
    data class Downloading(val fraction: Float) : PhoneAiState
    data object Ready : PhoneAiState
}

/** Anything that turns instructions and a text into one JSON object: the phone model or a cloud model. */
interface JsonModel {
    val name: String
    suspend fun json(system: String, prompt: String, maxTokens: Int = 1200): String
}
