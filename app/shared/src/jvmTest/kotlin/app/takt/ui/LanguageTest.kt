package app.takt.ui

import androidx.compose.ui.test.*
import app.takt.Appearance
import app.takt.Fixtures
import app.takt.TaktApp
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import app.takt.domain.text.Lang
import app.takt.platform.PlatformServices
import app.takt.ui.screens.AppModel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Iteration 4 §9: the system's language by default, a switch on the first screen, dictation set apart. */
@OptIn(ExperimentalTestApi::class)
class LanguageTest {
    @AfterTest fun reset() { Lang.current = "ru"; Lang.speech = null }

    private fun ComposeUiTest.open(system: String): AppModel {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(MemoryDocumentStore(), MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 0), systemLanguage = system)
        setContent { TaktApp(services, demo = false, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        return model!!
    }

    @Test fun startsInTheSystemLanguageOrEnglish() = runComposeUiTest {
        open("de-DE")
        waitForIdle()
        assertEquals("en", Lang.current)
        onNodeWithText("Skip").assertExists()
    }

    @Test fun ukrainianSystemGivesUkrainian() = runComposeUiTest {
        open("uk-UA")
        waitForIdle()
        assertEquals("uk", Lang.current)
        assertEquals("uk-UA", Lang.speechLocale)
    }

    @Test fun theFirstScreenSwitchesLanguageInOneTap() = runComposeUiTest {
        val m = open("ru-RU")
        waitForIdle()
        onNodeWithText("English").performScrollTo().performClick()
        waitForIdle()
        assertEquals("en", Lang.current)
        onNodeWithText("Skip").assertExists()
        waitUntil(timeoutMillis = 3_000) { m.data.value.settings.language == "en" }
    }

    @Test fun dictationLanguageIsSetApart() = runComposeUiTest {
        val m = open("uk-UA")
        waitForIdle()
        m.setSpeechLanguage("ru")
        assertEquals("uk", Lang.current)
        assertEquals("ru-RU", Lang.speechLocale)
        m.setSpeechLanguage("auto")
        assertEquals("uk-UA", Lang.speechLocale)
    }
}
