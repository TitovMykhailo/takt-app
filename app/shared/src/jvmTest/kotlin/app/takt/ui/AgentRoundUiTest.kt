package app.takt.ui

import androidx.compose.ui.test.*
import app.takt.Appearance
import app.takt.Fixtures
import app.takt.TaktApp
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import app.takt.platform.PlatformServices
import app.takt.ui.nav.Route
import app.takt.ui.screens.AppModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the iteration-4 agent users stumbled on in the screens; each was seen first, then fixed. */
@OptIn(ExperimentalTestApi::class)
class AgentRoundUiTest {
    private fun ComposeUiTest.open(): AppModel {
        var model: AppModel? = null
        val services = PlatformServices(PlatformStorage(MemoryDocumentStore(), MemoryBlobStore(), "тест"), clock = Fixtures.clock(9, 0))
        setContent { TaktApp(services, demo = false, appearance = Appearance(dark = false, reduceMotion = true)) { model = it } }
        waitForIdle()
        return model!!
    }

    private fun ComposeUiTest.plan(m: AppModel, phrase: String) {
        m.phrase = phrase
        m.parsePhrase()
        waitUntil(timeoutMillis = 5_000) { m.nav.current == Route.Review }
        waitForIdle()
    }

    @Test fun theArrowOnAPlanCardOpensIt() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("2m")) {
        // Oleg, Taras, Vika: the «>» on a plan card did nothing.
        val m = open()
        plan(m, "завтра купить хлеб")
        // The card's own action is named on its click; the arrow is a button of its own with the same name.
        onNodeWithContentDescription("Изменить дело 1", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(Route.Edit, m.nav.current)
    }

    @Test fun anEmptyTitleIsSaidNextToTheButton() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("2m")) {
        // Vika: «Готово» with no name did nothing she could see; the message was at the end of the form.
        val m = open()
        plan(m, "завтра купить хлеб")
        m.editReviewItem(0)
        waitForIdle()
        m.updateDraft { it.copy(title = "") }
        m.saveDraft()
        waitForIdle()
        onNodeWithText("Введи название.", substring = true).assertIsDisplayed()
    }

    @Test fun aSavedPlanIsNotAnUnfinishedOne() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("2m")) {
        // Max, Taras: «You have an unfinished plan» stayed on the home screen after the plan was saved.
        val m = open()
        plan(m, "завтра в 10 к врачу")
        m.acceptReview()
        waitUntil(timeoutMillis = 5_000) { m.data.value.events.isNotEmpty() }
        mainClock.advanceTimeBy(5_000)
        waitForIdle()
        assertTrue(m.planDraft.isEmpty, "saved, so nothing is unfinished: ${m.planDraft}")
        onNodeWithText("У тебя остался незавершённый план").assertDoesNotExist()
    }

    @Test fun anEmptyTodaySaysTomorrowHasPlans() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("2m")) {
        // Iryna: after planning tomorrow the app opened on an empty today, as if the plan were gone.
        val m = open()
        plan(m, "завтра в 10 к врачу")
        m.acceptReview()
        waitUntil(timeoutMillis = 5_000) { m.data.value.events.isNotEmpty() }
        m.nav.reset(Route.Day)
        m.day = m.today
        waitForIdle()
        onNodeWithText("На завтра уже 1 дело", substring = true, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun aPhraseThatWasCarriedOutIsNotAnUnfinishedPlan() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("2m")) {
        // Taras: «У тебя остался незавершённый план» stayed after a move that was done.
        val m = open()
        plan(m, "завтра в 10 к врачу")
        m.acceptReview()
        waitUntil(timeoutMillis = 5_000) { m.data.value.events.isNotEmpty() }
        waitForIdle()
        // The first saved plan ends the first run a moment later; open the voice screen after that.
        mainClock.advanceTimeBy(5_000)
        waitForIdle()
        m.openVoice(typed = true)
        waitUntil(timeoutMillis = 3_000) { m.nav.current == Route.Voice }
        m.phrase = "перенеси врача на 14"
        waitForIdle()
        waitUntil(timeoutMillis = 3_000) { !m.planDraft.isEmpty }
        assertTrue(!m.planDraft.isEmpty, "the phrase is kept while it is being said")
        m.parsePhrase()
        waitUntil(timeoutMillis = 5_000) { m.nav.current == Route.Review }
        m.acceptReview()
        waitUntil(timeoutMillis = 5_000) { m.data.value.events.any { it.startMinute == 14 * 60 } }
        waitForIdle()
        assertTrue(m.planDraft.isEmpty, "nothing is left unfinished: ${m.planDraft}")
    }
}
