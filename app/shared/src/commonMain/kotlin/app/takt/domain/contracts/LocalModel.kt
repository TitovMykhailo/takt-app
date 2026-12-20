package app.takt.domain.contracts

import kotlinx.serialization.Serializable

/**
 * A language model asked only when the rule-based parser is unsure: Apple's on-device model (iOS 26) or a cloud
 * model the person connected with their own key (any older phone). It never changes the calendar: its answer is
 * decoded, checked by ordinary code and shown on the review screen like any other parse.
 */
interface LanguageModel {
    /** Shown to people, e.g. «Apple Intelligence» or «Groq». */
    val name: String

    /** False for cloud models: the phrase leaves the device. */
    val onDevice: Boolean

    fun availability(): Availability

    /** Returns the answer as JSON in the shape of [ModelAnswer]; throws when the model fails. */
    suspend fun answer(instructions: String, prompt: String): String
}

/** What the model must return (the Swift side generates exactly these fields). */
@Serializable
data class ModelAnswer(
    /** `create`, `recolor` or `none`. */
    val action: String,
    val events: List<ModelEvent> = emptyList(),
    /** For `recolor`: the id of an existing event from the list in the instructions. */
    val recolorId: String = "",
    /** For `recolor`: a colour key (gray, yellow, lime, sky, pink, orange, aqua). */
    val recolorColor: String = "",
    /** For `none`: a short question in Russian. */
    val question: String = "",
)

@Serializable
data class ModelEvent(
    val title: String,
    /** `YYYY-MM-DD`. */
    val date: String,
    /** `HH:MM`, or empty when no time was said. */
    val start: String = "",
    /** Duration in minutes, 0 when not said. */
    val minutes: Int = 0,
    val color: String = "gray",
)
