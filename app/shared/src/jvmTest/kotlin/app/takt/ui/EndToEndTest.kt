package app.takt.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import app.takt.Appearance
import app.takt.Fixtures
import app.takt.TaktApp
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import app.takt.platform.PlatformServices
import app.takt.ui.screens.AppModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** §9.1: first launch → day → «+» → voice or manual → review → save → restart → the event is still there. */
@OptIn(ExperimentalTestApi::class)
class EndToEndTest {
    private val doc = MemoryDocumentStore()
    private val blobs = MemoryBlobStore()
    private fun services() = PlatformServices(PlatformStorage(doc, blobs, "память теста"), clock = Fixtures.clock(8, 0))

    @Test
    fun manualEventSurvivesRestart() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        var restarted by mutableStateOf(false)
        setContent {
            // Two separate app instances over the same storage: the second one is the «restart».
            if (!restarted) TaktApp(services(), appearance = Appearance(dark = false, reduceMotion = true)) { model = it }
            else TaktApp(services(), appearance = Appearance(dark = false, reduceMotion = true)) { model = it }
        }
        waitForIdle()
        onNodeWithText("Пропустить").performClick()
        waitForIdle()
        onNodeWithText("Пока ничего не запланировано").assertExists()
        onNodeWithText("Ввести текстом").performClick()
        waitForIdle()
        onNodeWithText("Вручную").performScrollTo().performClick()
        waitForIdle()
        onNode(hasSetTextAction() and hasContentDescription("Название")).performTextInput("Бассейн")
        onNode(hasSetTextAction() and hasContentDescription("Начало")).performTextReplacement("07:30")
        onNodeWithText("Сохранить").performClick()
        waitForIdle()
        onNodeWithText("Бассейн").assertExists()
        assertTrue(doc.text!!.contains("Бассейн"))

        restarted = true
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Бассейн").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Бассейн").assertExists()
        onNodeWithText("07:30–08:00").assertExists()
        assertEquals(1, model!!.data.value.events.size)
    }

    @Test
    fun voicePhraseThroughReview() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        setContent { TaktApp(services(), appearance = Appearance(dark = false, reduceMotion = true)) }
        waitForIdle()
        onNodeWithText("Ввести текстом").performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("Завтра в семь вечера скалодром на полтора часа, выдели синим. И в пять вечера забрать заказ")
        onNodeWithText("Составить план").performClick()
        waitForIdle()
        onNodeWithText("Сохранить мой день").performClick()
        waitForIdle()
        // The day after the reference date opens with both events.
        onNodeWithText("19 декабря").assertExists()
        onNodeWithText("Скалодром").assertExists()
        onNodeWithText("19:00–20:30").assertExists()
        onNodeWithText("Забрать заказ").assertExists()
        onNodeWithText("17:00–17:30").assertExists()
    }

    @Test
    fun deleteCanBeUndone() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        var model: AppModel? = null
        setContent { TaktApp(services(), demo = true, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        onNodeWithText("Йога").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitForIdle()
        onNodeWithText("Удалить событие").performScrollTo().performClick()
        waitForIdle()
        assertEquals(7, model!!.data.value.events.size)
        onNodeWithContentDescription("Отменить").performClick()
        waitForIdle()
        assertEquals(8, model!!.data.value.events.size)
    }
}
