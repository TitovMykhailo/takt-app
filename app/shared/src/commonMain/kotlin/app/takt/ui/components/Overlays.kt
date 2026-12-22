package app.takt.ui.components

import app.takt.domain.text.tr

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.takt.domain.contracts.AlertPresenter
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.Radius
import app.takt.ui.theme.TaktType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/** State of the shared Compose alert (desktop, web, and the fallback everywhere). */
@Stable
class AlertState : AlertPresenter {
    class Request(val title: String, val text: String, val confirm: String, val safe: String, val answer: CompletableDeferred<Boolean>, val third: String? = null, val chosen: CompletableDeferred<Int?>? = null)

    var current by mutableStateOf<Request?>(null)
        private set

    override suspend fun confirm(title: String, text: String, confirmLabel: String, safeLabel: String): Boolean {
        current?.answer?.complete(false)
        val r = Request(title, text, confirmLabel, safeLabel, CompletableDeferred())
        current = r
        return try { r.answer.await() } finally { if (current === r) current = null }
    }

    override suspend fun choose(title: String, text: String, primary: String, secondary: String, cancel: String): Int? {
        current?.answer?.complete(false)
        current?.chosen?.complete(null)
        val chosen = CompletableDeferred<Int?>()
        val r = Request(title, text, primary, cancel, CompletableDeferred(), third = secondary, chosen = chosen)
        current = r
        return try { chosen.await() } finally { if (current === r) current = null }
    }

    fun answer(value: Boolean) {
        current?.answer?.complete(value)
        current?.chosen?.complete(if (value) 0 else null)
        current = null
    }

    fun pick(index: Int?) {
        current?.chosen?.complete(index)
        current?.answer?.complete(index == 0)
        current = null
    }
}

/**
 * The alert: title, text, actions in a column — the main action on top, the safe one below with focus.
 * Escape and Back answer «no»; focus returns to where it was because the screen below keeps its focus owner.
 */
@Composable
fun AlertHost(state: AlertState) {
    val r = state.current ?: return
    val c = LocalTaktColors.current
    val safeFocus = remember(r) { FocusRequester() }
    LaunchedEffect(r) { safeFocus.requestFocus() }
    app.takt.ui.nav.NavigationBack(enabled = true) { state.answer(false) }
    Box(
        Modifier.fillMaxSize().background(Color(0x6B0F172A))
            // Taps on the dimmed backdrop are swallowed with a plain gesture, not clickable(): a clickable merges the
            // semantics of everything inside it, and merging the alert's paneTitle crashes (it froze the web app).
            .pointerInput(Unit) { detectTapGestures { } }
            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { state.answer(false); true } else false }
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(Radius.alert)
        Column(
            Modifier.widthIn(max = 320.dp).fillMaxWidth()
                .dropShadow(shape, Shadow(60.dp, spread = (-20).dp, color = Color(0x730F172A), offset = DpOffset(0.dp, 30.dp)))
                .clip(shape).background(c.card).verticalScroll(rememberScrollState())
                .semantics { paneTitle = r.title }
                .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(r.title, style = TaktType.subhead.copy(textAlign = TextAlign.Center), modifier = Modifier.semantics { heading() })
            BasicText(r.text, style = TaktType.body.copy(color = c.muted, textAlign = TextAlign.Center), modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp))
            if (r.third != null) {
                // A choice: the safe way out is the main button and has focus; leaving things as they are is quieter.
                PrimaryButton(r.confirm, { state.pick(0) }, radius = Radius.inner, modifier = Modifier.focusRequester(safeFocus))
                PrimaryButton(r.third, { state.pick(1) }, style = ButtonStyle.White, radius = Radius.inner)
                PrimaryButton(r.safe, { state.pick(null) }, style = ButtonStyle.White, radius = Radius.inner)
            } else {
                PrimaryButton(r.confirm, { state.answer(true) }, radius = Radius.inner)
                PrimaryButton(r.safe, { state.answer(false) }, style = ButtonStyle.White, radius = Radius.inner, modifier = Modifier.focusRequester(safeFocus))
            }
        }
    }
}

/** Bottom sheet: screen background, grabber 40 × 5, radius 28 on top, one close cross. */
@Composable
fun BottomSheet(title: String, onClose: () -> Unit, autoFocus: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalTaktColors.current
    val first = remember { FocusRequester() }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    Box(
        Modifier.fillMaxSize().background(Color(0x6B0F172A))
            // A tap outside closes (see AlertHost on why not clickable()); screen readers close with Escape/Back.
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { onClose(); true } else false },
        contentAlignment = Alignment.BottomCenter,
    ) {
        // Reduce Motion: the sheet fades in where it stands instead of sliding up.
        val still = app.takt.ui.theme.LocalTaktSettings.current.reduceMotion
        AnimatedVisibility(shown, enter = if (still) fadeIn(tween(150)) else slideInVertically(tween(220, easing = PressEasing)) { it / 3 } + fadeIn(tween(200)), exit = fadeOut()) {
            val shape = RoundedCornerShape(topStart = Radius.sheet, topEnd = Radius.sheet)
            Column(
                Modifier.widthIn(max = 540.dp).fillMaxWidth()
                    .dropShadow(shape, Shadow(40.dp, spread = (-12).dp, color = Color(0x4D0F172A), offset = DpOffset(0.dp, (-12).dp)))
                    .clip(shape).background(c.bg)
                    // Taps on the sheet itself do not reach the backdrop (which closes it).
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = title }
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp + safe().calculateBottomPadding()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 4.dp).size(40.dp, 5.dp).clip(RoundedCornerShape(99.dp)).background(c.grabber))
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(title, style = TaktType.h2, modifier = Modifier.weight(1f).semantics { heading() })
                    IconButton(app.takt.ui.art.TaktIcon.Close, tr("Закрыть"), onClose, modifier = Modifier.focusRequester(first))
                }
                content()
            }
        }
    }
    LaunchedEffect(shown) { if (shown && autoFocus) runCatching { first.requestFocus() } }
}

/** One toast at a time, above the dock; with «Отменить» it stays 6.5 s, otherwise 3.2 s. */
@Stable
class ToastState {
    class Message(val text: String, val undo: (() -> Unit)?, val id: Long)

    var current by mutableStateOf<Message?>(null)
        private set
    private var seq = 0L

    fun show(text: String, undo: (() -> Unit)? = null) {
        current = Message(text, undo, ++seq)
    }

    fun dismiss() { current = null }

    /** Told when the person taps «Отменить» (counted, privately, as an undo). */
    var undone: () -> Unit = {}
}

@Composable
fun ToastHost(state: ToastState, bottomOffset: androidx.compose.ui.unit.Dp) {
    val m = state.current ?: return
    val c = LocalTaktColors.current
    LaunchedEffect(m.id) {
        delay(if (m.undo != null) 6500 else 3200)
        if (state.current?.id == m.id) state.dismiss()
    }
    Box(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = bottomOffset), contentAlignment = Alignment.BottomCenter) {
        val shape = RoundedCornerShape(Radius.button)
        Row(
            Modifier.widthIn(max = 540.dp).fillMaxWidth()
                .dropShadow(shape, Shadow(36.dp, spread = (-12).dp, color = Color(0x800F172A), offset = DpOffset(0.dp, 16.dp)))
                .clip(shape).background(c.toast).heightIn(min = 56.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(m.text, style = TaktType.bodyStrong.copy(color = Color.White, fontSize = androidx.compose.ui.unit.TextUnit(15f, androidx.compose.ui.unit.TextUnitType.Sp)), modifier = Modifier.weight(1f))
            val undo = m.undo
            if (undo != null) {
                Box(
                    Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { state.dismiss(); undo(); state.undone() }
                        .semantics { role = Role.Button; contentDescription = tr("Отменить") }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { BasicText(tr("Отменить"), style = TaktType.bodyStrong.copy(color = Color(0xFFC9F27E))) }
            }
        }
    }
}

