package app.takt

import app.takt.domain.text.tr

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.takt.data.CalendarRepository
import app.takt.data.LoadState
import kotlinx.coroutines.launch
import app.takt.logic.Demo
import app.takt.platform.PlatformServices
import app.takt.ui.art.Tik
import app.takt.ui.components.*
import app.takt.ui.nav.LocalNavigator
import app.takt.ui.nav.NavigationBack
import app.takt.ui.nav.Navigator
import app.takt.ui.nav.Route
import app.takt.ui.screens.*
import app.takt.ui.theme.*

/** Look options that the platform passes in (system dark mode, Increase Contrast, Reduce Motion). */
data class Appearance(val dark: Boolean? = null, val highContrast: Boolean = false, val reduceMotion: Boolean = false)

/**
 * Root of the app on every platform: theme, one [AppModel], navigation between the 17 screens, the dock,
 * alerts and toasts. [demo] fills an empty calendar with the demo day (explicit demo mode only).
 */
@Composable
fun TaktApp(services: PlatformServices, demo: Boolean = false, appearance: Appearance = Appearance(), onModel: (AppModel) -> Unit = {}) {
    val dark = appearance.dark ?: isSystemInDarkTheme()
    TaktTheme(dark = dark, settings = TaktSettings(appearance.highContrast, appearance.reduceMotion)) {
        val scope = rememberCoroutineScope()
        val alertState = remember { AlertState() }
        val toast = remember { ToastState() }
        val repo = remember { CalendarRepository(services.storage, { services.clock.timeZone().id }, ::newId) }
        val images = remember { BlobImages(services.storage.blobs) }
        val nav = remember { Navigator(Route.Day) }
        val model = remember { AppModel(services, repo, scope, nav, toast, services.nativeAlert ?: alertState, images) }
        val state by repo.state.collectAsState()
        var memoryOnly by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            onModel(model)
            repo.load()
            if (repo.state.value == LoadState.Ready) {
                model.afterLoad()
                if (demo && repo.data.value.events.isEmpty()) {
                    repo.update { it.copy(events = Demo.day(model.today, model.zone, ::newId, app.takt.domain.text.Lang.resolve(repo.data.value.settings.language, services.systemLanguage)), settings = it.settings.copy(started = true)) }
                }
                if (!repo.data.value.settings.started) nav.reset(Route.Start)
            }
        }
        LaunchedEffect(Unit) { repo.saveErrors.collect { toast.show(it) } }
        // Back in the app: the phone calendar may have changed meanwhile.
        androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
            model.onTick(foreground = true)
            onPauseOrDispose {}
        }
        LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(60_000)
                model.refreshToday()
                model.onTick()
            }
        }
        val haptics = rememberComposeHaptics()
        val data by repo.data.collectAsState()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val scale = data.settings.textScale.coerceIn(1f, 1.5f)
        CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale * scale),
            LocalModel provides model, LocalNavigator provides nav, LocalBlobImages provides images, LocalHaptics provides haptics,
            LocalBackdrop provides data.settings.background, app.takt.ui.art.LocalTikCostume provides data.settings.tikCostume,
        ) {
            MeasureWidth {
                val c = LocalTaktColors.current
                Box(Modifier.fillMaxSize().background(c.bg)) {
                    // While locked, the screens stay alive (nothing typed is lost) but hidden from touch and VoiceOver.
                    Box(Modifier.fillMaxSize().then(if (model.locked) Modifier.clearAndSetSemantics {} else Modifier)) {
                        when (val s = state) {
                            LoadState.Loading -> Splash()
                            is LoadState.Failed -> if (memoryOnly) Screens(model) else LoadError(s.message, retry = { scope.launch { repo.load() } }, proceed = { memoryOnly = true; toast.show(tr("Работаешь без сохранения: изменения пропадут после закрытия.")) })
                            LoadState.Ready -> Screens(model)
                        }
                    }
                    if (model.locked) LockScreen()
                    AlertHost(alertState)
                    ToastHost(toast, bottomOffset = (if (nav.current.isRoot && nav.current != Route.Start) DockHeight else 88.dp) + safe().calculateBottomPadding())
                }
            }
        }
    }
}

@Composable
private fun Screens(m: AppModel) {
    val nav = m.nav
    val route = nav.current
    val wide = LocalScreenWidth.current >= 900.dp
    NavigationBack(enabled = nav.canPop) { m.back() }
    LaunchedEffect(route) { m.refreshToday() }
    // The screen under a sheet stays visible: «Добавить» opens over the day.
    val under = if (route == Route.Add) nav.stack.getOrNull(nav.stack.size - 2)?.route ?: Route.Day else route
    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape && nav.canPop && route != Route.Add) { m.back(); true } else false
        },
    ) {
        val depth = nav.stack.size
        var lastDepth by remember { mutableStateOf(depth) }
        val forward = depth >= lastDepth
        SideEffect { lastDepth = depth }
        val reduce = LocalTaktSettings.current.reduceMotion
        AnimatedContent(
            targetState = under,
            contentKey = { r -> if (r is Route.Detail) "detail-" + r.id else r.key },
            transitionSpec = {
                val ease = PressEasing
                when {
                    reduce -> EnterTransition.None togetherWith ExitTransition.None
                    initialState.isRoot && targetState.isRoot -> fadeIn(tween(200)) togetherWith fadeOut(tween(140))
                    forward -> (slideInHorizontally(tween(300, easing = ease)) { it / 3 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(300, easing = ease)) { -it / 8 } + fadeOut(tween(220)))
                    else -> ((slideInHorizontally(tween(300, easing = ease)) { -it / 8 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(300, easing = ease)) { it / 3 } + fadeOut(tween(220)))).apply { targetContentZIndex = -1f }
                }
            },
            label = "screen",
        ) { r ->
            ScreenFor(r, wide)
        }
        if (under == Route.Day || under == Route.Inbox || under == Route.Profile) {
            val landscape = LocalScreenWidth.current > 700.dp
            val data by m.data.collectAsState()
            Dock(
                when (under) { Route.Profile -> Tab.Profile; Route.Inbox -> Tab.Inbox; else -> Tab.Day },
                onTab = { nav.reset(when (it) { Tab.Profile -> Route.Profile; Tab.Inbox -> Route.Inbox; Tab.Day -> Route.Day }) },
                onAdd = { nav.push(Route.Add, "add") },
                onVoice = { m.quickVoice() },
                modifier = Modifier.align(Alignment.BottomCenter),
                landscape = landscape,
                inbox = remember(data, m.today) { m.inbox(data).size },
            )
        }
        if (route == Route.Add) AddSheet()
        m.quick?.let { QuickSheet(it) }
        m.picker?.let { app.takt.ui.components.PickerSheet(it, m.services.keyboardFirst) { m.picker = null } }
    }
}

@Composable
private fun ScreenFor(r: Route, wide: Boolean) {
    when (r) {
        Route.Start -> StartScreen()
        Route.Day -> if (wide) {
            // iPad and wide windows: the day and the month side by side.
            Row(Modifier.fillMaxSize()) {
                DayScreen(Modifier.weight(1.2f))
                MonthScreen(Modifier.weight(1f), embedded = true)
            }
        } else DayScreen()
        Route.Month -> MonthScreen()
        Route.Inbox -> InboxScreen()
        Route.Voice -> VoiceScreen()
        Route.Review -> ReviewScreen()
        Route.Edit -> EditorScreen()
        is Route.Detail -> if (wide) {
            // Side by side on wide windows: the day stays on the left.
            Row(Modifier.fillMaxSize()) {
                DayScreen(Modifier.weight(1f))
                DetailScreen(r.id, Modifier.weight(1f))
            }
        } else DetailScreen(r.id)
        Route.Files -> FilesScreen()
        Route.Stickers -> StickersScreen()
        Route.Scan -> ScanScreen()
        Route.PaperText -> PaperTextScreen()
        Route.Plan -> PlanScreen()
        Route.Proposal -> ProposalScreen()
        Route.Stats -> StatsScreen()
        Route.Profile -> ProfileScreen()
        Route.Transfer -> TransferScreen()
        Route.Theme -> ThemeScreen()
        Route.Ai -> AiScreen()
        Route.Cloud -> app.takt.ui.screens.CloudScreen()
        Route.Alerts -> AlertsScreen()
        Route.Page -> PageScreen()
        Route.Connect -> ConnectScreen()
        Route.People -> PeopleScreen()
        Route.Story -> StoryScreen()
        Route.Tik -> TikScreen()
        Route.Plus -> PlusScreen()
        is Route.Focus -> FocusScreen(r.id)
        Route.Search -> SearchScreen()
        Route.Meeting -> MeetingScreen()
        Route.Meetings -> MeetingsScreen()
        Route.Add -> DayScreen()
    }
}

@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Tik(Modifier.size(120.dp, 115.dp)) }
}

@Composable
private fun LoadError(message: String, retry: () -> Unit, proceed: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Tik(Modifier.size(132.dp, 126.dp))
        BasicText(tr("Не удалось открыть календарь"), style = TaktType.h2.copy(textAlign = TextAlign.Center), modifier = Modifier.semantics { heading() })
        BasicText(message, style = TaktType.body.copy(textAlign = TextAlign.Center))
        Box(Modifier.widthIn(max = 360.dp)) { PrimaryButton(tr("Попробовать снова"), retry) }
        TextAction(tr("Продолжить без сохранения"), proceed)
    }
}
