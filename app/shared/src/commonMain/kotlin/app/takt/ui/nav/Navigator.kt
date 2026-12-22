package app.takt.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.remember
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

/** The screens. Tabs ([Day], [Inbox], [Profile] — «Ещё») and [Start] are roots; the others are children on the stack. */
sealed interface Route {
    val key: String
    data object Start : Route { override val key = "start" }
    data object Day : Route { override val key = "day" }
    /** «Входящие»: tasks without a time, waiting for a window. */
    data object Inbox : Route { override val key = "inbox" }
    data object Month : Route { override val key = "month" }
    data object Add : Route { override val key = "add" }
    data object Voice : Route { override val key = "voice" }
    data object Review : Route { override val key = "review" }
    data object Edit : Route { override val key = "edit" }
    data class Detail(val id: String) : Route { override val key = "detail" }
    /** The focus timer of one event. */
    data class Focus(val id: String) : Route { override val key = "focus" }
    data object Files : Route { override val key = "files" }
    data object Stickers : Route { override val key = "stickers" }
    data object Scan : Route { override val key = "scan" }
    data object PaperText : Route { override val key = "text" }
    data object Plan : Route { override val key = "plan" }
    data object Proposal : Route { override val key = "proposal" }
    data object Stats : Route { override val key = "stats" }
    data object Profile : Route { override val key = "profile" }
    data object Transfer : Route { override val key = "transfer" }
    data object Theme : Route { override val key = "theme" }
    data object Ai : Route { override val key = "ai" }
    data object Cloud : Route { override val key = "cloud" }
    data object Alerts : Route { override val key = "alerts" }
    data object Page : Route { override val key = "page" }
    data object Connect : Route { override val key = "connect" }
    data object People : Route { override val key = "people" }
    data object Story : Route { override val key = "story" }
    data object Search : Route { override val key = "search" }
    data object Meeting : Route { override val key = "meeting" }
    data object Meetings : Route { override val key = "meetings" }
    data object Tik : Route { override val key = "tik" }
    data object Plus : Route { override val key = "plus" }

    val isRoot: Boolean get() = this == Start || this == Day || this == Inbox || this == Profile
}

/**
 * Stack navigation. Each entry remembers which control opened the next screen ([focusKey]) so focus can go
 * back to it when the child closes. Platform hooks ([onPush]/[onPop]) mirror the stack in browser history.
 */
@Stable
class Navigator(start: Route) {
    class Entry(val route: Route, var focusKey: String? = null)

    var stack by mutableStateOf(listOf(Entry(start)))
        private set
    val current: Route get() = stack.last().route
    /** Key of the control to focus after a pop; consumed by [returnFocus]. */
    var pendingFocus by mutableStateOf<String?>(null)
        private set

    var onPush: ((Route) -> Unit)? = null
    var onReset: ((Route) -> Unit)? = null

    fun push(route: Route, from: String? = null) {
        stack.last().focusKey = from
        stack = stack + Entry(route)
        onPush?.invoke(route)
    }

    /** Opens a root (tab, or the day after a save) and clears the stack. */
    fun reset(route: Route) {
        pendingFocus = null
        stack = listOf(Entry(route))
        onReset?.invoke(route)
    }

    /** Replaces the top entry (e.g. scan → recognised text). */
    fun replace(route: Route) {
        stack = stack.dropLast(1) + Entry(route)
    }

    val canPop: Boolean get() = stack.size > 1

    fun pop(): Boolean {
        if (!canPop) return false
        stack = stack.dropLast(1)
        pendingFocus = stack.last().focusKey
        return true
    }

    fun consumeFocus(key: String): Boolean {
        if (pendingFocus != key) return false
        pendingFocus = null
        return true
    }
}

val LocalNavigator = compositionLocalOf<Navigator> { error("No navigator") }

/** Gives focus back to this control when the child screen it opened is closed. */
fun Modifier.returnFocus(key: String): Modifier = composed {
    val nav = LocalNavigator.current
    val req = remember { FocusRequester() }
    LaunchedEffect(nav.pendingFocus) {
        if (nav.pendingFocus == key && nav.consumeFocus(key)) runCatching { req.requestFocus() }
    }
    focusRequester(req)
}

/** System Back (Android predictive back, iOS swipe where provided, browser and desktop dispatchers). */
@Composable
fun NavigationBack(enabled: Boolean, onBack: () -> Unit) {
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = enabled,
        onBackCompleted = onBack,
    )
}
