package app.takt

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import app.takt.platform.bindHistory
import app.takt.platform.demoRequested
import app.takt.platform.prefersMoreContrast
import app.takt.platform.prefersReducedMotion
import app.takt.platform.webServices

/** Web entry point. `?demo` fills an empty calendar with the demo day. */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val services = webServices()
    val appearance = Appearance(highContrast = prefersMoreContrast(), reduceMotion = prefersReducedMotion())
    ComposeViewport {
        TaktApp(services, demo = demoRequested(), appearance = appearance) { m -> bindHistory(m.nav, m::back) }
    }
}
