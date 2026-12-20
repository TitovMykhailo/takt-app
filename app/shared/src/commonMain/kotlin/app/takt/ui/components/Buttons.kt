package app.takt.ui.components

import app.takt.domain.text.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.takt.domain.contracts.Haptics
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.LocalTaktMetrics
import app.takt.ui.theme.Radius
import app.takt.ui.theme.TaktType

val LocalHaptics = compositionLocalOf<Haptics> { object : Haptics { override fun light() {} ; override fun success() {} } }

/** Haptics through Compose: UIImpactFeedbackGenerator on iOS, HapticFeedback on Android, nothing on desktop and web. */
@Composable
fun rememberComposeHaptics(): Haptics {
    val fb = LocalHapticFeedback.current
    return remember(fb) {
        object : Haptics {
            override fun light() = fb.performHapticFeedback(HapticFeedbackType.ContextClick)
            override fun success() = fb.performHapticFeedback(HapticFeedbackType.ToggleOn)
        }
    }
}

enum class ButtonStyle { Primary, White, OnCobalt }

/**
 * The tactile main button: 56 high, radius 16, a 4 px bottom edge one tone darker and a 25 % coloured glow.
 * Pressed, the edge shrinks to 1, the face moves down 3 and scales to 0.97 in 160 ms.
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: ButtonStyle = ButtonStyle.Primary,
    icon: TaktIcon? = null,
    radius: Dp = Radius.button,
) {
    val c = LocalTaktColors.current
    val haptics = LocalHaptics.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val f by pressFraction(pressed && enabled)
    val shape = RoundedCornerShape(radius)
    val (face, edge, ink) = when {
        !enabled && style == ButtonStyle.Primary -> Triple(c.disabledFill, c.disabledEdge, c.disabledText)
        style == ButtonStyle.Primary -> Triple(c.accent, c.accentEdge, Color.White)
        style == ButtonStyle.OnCobalt -> Triple(if (enabled) Color.White else Color.White.copy(alpha = 0.72f), Color(0x59141650), if (enabled) Color(0xFF1E293B) else c.accentEdge)
        else -> Triple(c.card, c.secondaryEdge, c.ink)
    }
    val glow = when (style) {
        ButtonStyle.Primary -> if (enabled) c.accent.copy(alpha = 0.25f) else Color.Transparent
        ButtonStyle.OnCobalt -> Color(0x730A0C3C)
        ButtonStyle.White -> c.shadow.copy(alpha = if (c.dark) 0.5f else 0.18f)
    }
    val edgeDp = 4.dp - 3.dp * f
    Box(
        modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .graphicsLayer { val s = 1f - 0.03f * f; scaleX = s; scaleY = s; translationY = 3.dp.toPx() * f }
            .dropShadow(shape, Shadow(radius = 24.dp, spread = (-4).dp, color = glow.copy(alpha = glow.alpha * (1f - 0.6f * f)), offset = DpOffset(0.dp, 10.dp)))
            .dropShadow(shape, Shadow(radius = 0.dp, color = edge, offset = DpOffset(0.dp, edgeDp)))
            .focusRing(interaction, shape, if (style == ButtonStyle.OnCobalt) Color.White else null)
            .clip(shape)
            .background(face)
            .then(if (style == ButtonStyle.White) Modifier.border(1.dp, c.hair, shape) else Modifier)
            .clickable(interaction, null, enabled = enabled, role = Role.Button) { haptics.light(); onClick() }
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, ink, 22.dp)
            BasicText(text, style = TaktType.button.copy(color = ink, textAlign = TextAlign.Center))
        }
    }
}

enum class IconStyle { Card, Plain, OnPaint, OnCobalt, Accent }

/** Round 44 (Android 48) icon button. [label] is the accessible name and tooltip text. */
@Composable
fun IconButton(
    icon: TaktIcon,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: IconStyle = IconStyle.Card,
    enabled: Boolean = true,
    iconSize: Dp = 22.dp,
    tint: Color? = null,
    size: Dp? = null,
    selected: Boolean? = null,
) {
    val c = LocalTaktColors.current
    val d = size ?: LocalTaktMetrics.current.iconButton
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val f by pressFraction(pressed && enabled)
    val haptics = LocalHaptics.current
    val ink = tint ?: when (style) {
        IconStyle.OnCobalt -> Color.White
        IconStyle.OnPaint -> Color(0xFF1E293B)
        IconStyle.Accent -> Color.White
        else -> c.ink
    }
    val bg = when (style) {
        IconStyle.Card -> c.card
        IconStyle.Plain -> Color.Transparent
        IconStyle.OnPaint -> Color.White.copy(alpha = 0.72f)
        IconStyle.OnCobalt -> Color.White.copy(alpha = 0.16f)
        IconStyle.Accent -> c.accent
    }
    Box(
        modifier
            .size(d)
            .graphicsLayer { val s = 1f - 0.03f * f; scaleX = s; scaleY = s; alpha = if (enabled) 1f else 0.45f }
            .then(if (style == IconStyle.Card) Modifier.softShadow(CircleShape, c.shadow, c.dark) else Modifier)
            .focusRing(interaction, CircleShape, if (style == IconStyle.OnCobalt) Color.White else null)
            .clip(CircleShape)
            .background(bg)
            .then(
                when (style) {
                    IconStyle.Card -> Modifier.border(1.dp, c.hair, CircleShape)
                    IconStyle.OnCobalt -> Modifier.border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                    else -> Modifier
                },
            )
            .clickable(interaction, null, enabled = enabled, role = Role.Button) { haptics.light(); onClick() }
            .semantics {
                contentDescription = label
                role = Role.Button
                if (selected != null) stateDescription = if (selected) tr("Выбрано") else tr("Не выбрано")
            },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, ink, iconSize) }
}

/** Quiet text action, e.g. «Удалить событие». */
@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color? = null, icon: TaktIcon? = null) {
    val c = LocalTaktColors.current
    val ink = color ?: c.accentText
    Row(
        modifier.sizeIn(minHeight = LocalTaktMetrics.current.minTarget).tactile(RoundedCornerShape(Radius.button), onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, ink, 20.dp)
        BasicText(text, style = TaktType.bodyStrong.copy(color = ink))
    }
}
