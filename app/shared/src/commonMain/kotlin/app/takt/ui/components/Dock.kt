package app.takt.ui.components

import app.takt.domain.text.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.art.Tik
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.Palette
import app.takt.ui.theme.TaktType

enum class Tab { Day, Inbox, Profile }

/** Height the dock covers above the bottom safe area, used to pad scrolling content. */
val DockHeight: Dp = 100.dp

/**
 * Floating white capsule with «Сегодня», «Входящие» and «Ещё» (navigation), and a separate round cobalt
 * microphone 64 to its right: the one main action, «Рассказать о делах». A long press offers the other ways.
 */
@Composable
fun Dock(current: Tab, onTab: (Tab) -> Unit, onAdd: () -> Unit, modifier: Modifier = Modifier, landscape: Boolean = false, onVoice: (() -> Unit)? = null, inbox: Int = 0) {
    val c = LocalTaktColors.current
    val haptics = LocalHaptics.current
    val bottom = safe().calculateBottomPadding()
    Box(
        modifier.fillMaxWidth()
            .then(
                app.takt.ui.theme.backdropEdge(app.takt.ui.theme.LocalBackdrop.current, c)?.let { edge ->
                    Modifier.background(Brush.verticalGradient(0f to edge.copy(alpha = 0f), 0.55f to edge, 1f to edge))
                } ?: Modifier,
            )
            .padding(start = 16.dp, end = 16.dp, top = if (landscape) 4.dp else 28.dp, bottom = (if (landscape) 4.dp else 12.dp) + bottom),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val shape = RoundedCornerShape(32.dp)
            Row(
                Modifier.weight(1f, fill = false).widthIn(max = 380.dp).fillMaxWidth()
                    .liftShadow(shape, c.shadow, c.dark).clip(shape).background(c.card).border(1.dp, c.hair, shape)
                    .padding(4.dp).selectableGroup().semantics { contentDescription = tr("Разделы") },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TabItem(tr("Сегодня"), current == Tab.Day, Modifier.weight(1f), landscape, { haptics.light(); onTab(Tab.Day) }) { on ->
                    Icon(TaktIcon.Home, if (on) c.accentText else c.muted, 24.dp, duo = if (on) c.duo else null)
                }
                TabItem(tr("Входящие"), current == Tab.Inbox, Modifier.weight(1f), landscape, { haptics.light(); onTab(Tab.Inbox) }, badge = inbox) { on ->
                    Icon(TaktIcon.Inbox, if (on) c.accentText else c.muted, 24.dp, duo = if (on) c.duo else null)
                }
                TabItem(tr("Ещё"), current == Tab.Profile, Modifier.weight(1f), landscape, { haptics.light(); onTab(Tab.Profile) }) { on ->
                    Icon(TaktIcon.More, if (on) c.accentText else c.muted, 22.dp, duo = if (on) c.duo else null)
                }
            }
            AddButton(onVoice ?: onAdd, if (landscape) 56.dp else 64.dp, onAdd, icon = TaktIcon.Mic, label = tr("Рассказать о делах"), longLabel = tr("Другие способы добавить"))
        }
    }
}

@Composable
private fun TabItem(label: String, on: Boolean, modifier: Modifier, landscape: Boolean, onClick: () -> Unit, badge: Int = 0, icon: @Composable (Boolean) -> Unit) {
    val c = LocalTaktColors.current
    val shape = RoundedCornerShape(28.dp)
    val interaction = remember { MutableInteractionSource() }
    val content: @Composable () -> Unit = {
        Box {
            icon(on)
            if (badge > 0) BasicText(
                if (badge > 99) "99+" else badge.toString(),
                style = TaktType.caption.copy(color = Color.White, textAlign = TextAlign.Center),
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-6).dp).clip(CircleShape).background(c.accent)
                    .padding(horizontal = 5.dp).widthIn(min = 18.dp),
            )
        }
        // One line always: a narrow phone or large text shrinks the label instead of breaking the word.
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val most = TaktType.caption.fontSize * (if (scale > 1.3f) 1.3f / scale else 1f)
        BasicText(
            label, style = TaktType.caption.copy(color = if (on) c.accentText else c.muted, textAlign = TextAlign.Center),
            maxLines = 1, softWrap = false,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = most * 0.7f, maxFontSize = most),
        )
    }
    val m = modifier.heightIn(min = if (landscape) 48.dp else 56.dp)
        .focusRing(interaction, shape)
        .clip(shape)
        .background(if (on) c.accentSoft else Color.Transparent)
        .selectable(on, interaction, null, role = Role.Tab, onClick = onClick)
        .then(if (badge > 0) Modifier.semantics { stateDescription = tr("{0} без времени", badge) } else Modifier)
        .padding(4.dp)
    if (landscape) Row(m, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) { content() }
    else Column(m, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) { content() }
}

/** The single «+»: round cobalt 64 with a bottom edge, outside the tab navigation. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AddButton(onClick: () -> Unit, size: Dp = 64.dp, onLongClick: (() -> Unit)? = null, icon: TaktIcon = TaktIcon.Plus, label: String = tr("Добавить"), longLabel: String = tr("Сказать голосом")) {
    val c = LocalTaktColors.current
    val haptics = LocalHaptics.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val f by pressFraction(pressed)
    Box(
        Modifier.size(size)
            .graphicsLayer { val s = 1f - 0.05f * f; scaleX = s; scaleY = s; translationY = 3.dp.toPx() * f }
            .dropShadow(CircleShape, Shadow(28.dp, spread = (-6).dp, color = c.accent.copy(alpha = 0.45f * (1 - 0.5f * f)), offset = DpOffset(0.dp, 12.dp)))
            .dropShadow(CircleShape, Shadow(0.dp, color = c.accentEdge, offset = DpOffset(0.dp, 4.dp - 3.dp * f)))
            .focusRing(interaction, CircleShape)
            .clip(CircleShape).background(c.accent)
            .combinedClickable(
                interaction, null, role = Role.Button,
                onLongClickLabel = if (onLongClick != null) longLabel else null,
                onLongClick = onLongClick?.let { { haptics.success(); it() } },
            ) { haptics.light(); onClick() }
            .semantics { contentDescription = label; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, Color.White, if (icon == TaktIcon.Plus) 30.dp else 28.dp) }
}
