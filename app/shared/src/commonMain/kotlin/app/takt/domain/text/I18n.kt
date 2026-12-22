package app.takt.domain.text

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The interface language. Russian strings are the keys (as in gettext): Russian shows them as they are,
 * English and Ukrainian look them up in [En] and [Uk]. A missing translation falls back to Russian, and tests list such gaps.
 */
object Lang {
    /** "ru", "uk" or "en". Compose state, so screens redraw when the person switches the language. */
    var current by mutableStateOf("ru")

    val en: Boolean get() = current == "en"
    val uk: Boolean get() = current == "uk"

    /** The language the person speaks to the app in: "ru", "uk" or "en"; null — the same as the interface. */
    var speech by mutableStateOf<String?>(null)

    /** BCP 47 tag for speech recognition and for reading the phrase. */
    val speechLocale: String get() = when (speech ?: current) { "en" -> "en-US"; "uk" -> "uk-UA"; else -> "ru-RU" }

    /** Which language "auto" means for a system language like "ru", "en-GB", "uk". */
    fun resolve(setting: String, system: String): String = when (setting) {
        "ru", "en", "uk" -> setting
        else -> when (system.lowercase().substringBefore('-').substringBefore('_')) {
            "uk" -> "uk"
            "ru", "be", "kk" -> "ru"
            else -> "en"
        }
    }
}

/** The text in the current language. */
fun tr(ru: String): String = when (Lang.current) {
    "en" -> En.words[ru] ?: ru
    "uk" -> Uk.words[ru] ?: ru
    else -> ru
}

/** A template: «Привет, {0}!» with its values. */
fun tr(ru: String, vararg args: Any?): String {
    var s = tr(ru)
    args.forEachIndexed { i, a -> s = s.replace("{$i}", a.toString()) }
    return s
}
