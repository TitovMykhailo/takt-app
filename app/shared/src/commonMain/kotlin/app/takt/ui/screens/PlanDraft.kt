package app.takt.ui.screens

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What the person has not saved yet: the phrase, the checked plan with their corrections, an unfinished edit.
 *
 * It lives in a local file of its own (a blob that is never synced, never backed up and never swept), is written a
 * moment after every change and is removed only when the plan is saved or the person confirms «Начать заново».
 * Leaving a screen, a restart, a lost connection or a crash keep it.
 */
@Serializable
data class PlanDraft(
    val version: Int = 1,
    /** The dictated or typed text. */
    val phrase: String = "",
    /** The phrase was typed («Ввести текстом»), so the field comes back instead of the microphone. */
    val typed: Boolean = false,
    /** The recognised tasks with the proposed times and every correction made on «Проверь план». */
    val items: List<ReviewItem> = emptyList(),
    /** An edit that was not saved (a new task, a change of an existing one, or a plan item being changed). */
    val editor: EditorDraft? = null,
    /** The index in [items] the editor is changing; null for a calendar task. */
    val editorItem: Int? = null,
    /** When it was last changed (epoch seconds). */
    val at: Long = 0,
) {
    val isEmpty: Boolean get() = phrase.isBlank() && items.isEmpty() && editor == null
    /** There is something the person would lose: recognised tasks or an edit (a bare phrase is cheap to retype). */
    val hasWork: Boolean get() = items.isNotEmpty() || editor != null

    fun encode(): ByteArray = json.encodeToString(serializer(), this).encodeToByteArray()

    companion object {
        /** The blob id; [app.takt.data.CalendarRepository] keeps it when sweeping unused files. */
        const val BLOB = "plan-draft"
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = false }

        /** A damaged or unknown draft is dropped, never a reason to fail the start of the app. */
        fun decode(bytes: ByteArray?): PlanDraft? =
            bytes?.let { runCatching { json.decodeFromString(serializer(), it.decodeToString()) }.getOrNull() }?.takeIf { it.version == 1 && !it.isEmpty }
    }
}
