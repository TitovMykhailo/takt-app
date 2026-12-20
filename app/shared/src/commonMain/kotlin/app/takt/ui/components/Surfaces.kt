package app.takt.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.LocalTaktSettings
import app.takt.ui.theme.Radius

/** `cubic-bezier(.3,.7,.4,1)` — the press curve of the prototype. */
val PressEasing = CubicBezierEasing(0.3f, 0.7f, 0.4f, 1f)

/** 160 ms press animation; instant with Reduce Motion. */
@Composable
fun pressFraction(pressed: Boolean): State<Float> {
    val reduce = LocalTaktSettings.current.reduceMotion
    return animateFloatAsState(if (pressed) 1f else 0f, if (reduce) snap() else tween(160, easing = PressEasing), label = "press")
}

/** Card shadow: `0 1 2 rgba(15,23,42,.04)` + `0 8 24 −10 rgba(15,23,42,.10)`. */
fun Modifier.softShadow(shape: Shape, base: Color, strong: Boolean = false): Modifier = this
    .dropShadow(shape, Shadow(radius = 2.dp, color = base.copy(alpha = if (strong) 0.30f else 0.04f), offset = DpOffset(0.dp, 1.dp)))
    .dropShadow(shape, Shadow(radius = 24.dp, spread = (-10).dp, color = base.copy(alpha = if (strong) 0.5f else 0.10f), offset = DpOffset(0.dp, 8.dp)))

/** Lifted shadow of the floating tab bar. */
fun Modifier.liftShadow(shape: Shape, base: Color, dark: Boolean): Modifier = this
    .dropShadow(shape, Shadow(radius = 6.dp, color = base.copy(alpha = if (dark) 0.3f else 0.05f), offset = DpOffset(0.dp, 2.dp)))
    .dropShadow(shape, Shadow(radius = 40.dp, spread = (-14).dp, color = base.copy(alpha = if (dark) 0.6f else 0.20f), offset = DpOffset(0.dp, 18.dp)))

/** White card with a light 1 px border and a soft diffuse shadow; never a dark outline. */
@Composable
fun Modifier.card(radius: Dp = Radius.card, color: Color? = null): Modifier {
    val c = LocalTaktColors.current
    val shape = RoundedCornerShape(radius)
    return this
        .softShadow(shape, c.shadow, c.dark)
        .clip(shape)
        .background(color ?: c.card)
        .border(1.dp, c.hair, shape)
}

/** Visible keyboard focus: 3 px cobalt outline 2 px outside the shape (`:focus-visible`). */
@Composable
fun Modifier.focusRing(interaction: MutableInteractionSource, shape: Shape, color: Color? = null): Modifier {
    val focused by interaction.collectIsFocusedAsState()
    val c = color ?: LocalTaktColors.current.accent
    return if (focused) this.border(3.dp, c, shape) else this
}

/** Clickable with a press scale of 0.97, a focus ring and a light haptic tick. */
fun Modifier.tactile(
    shape: Shape = RoundedCornerShape(Radius.card),
    enabled: Boolean = true,
    role: Role = Role.Button,
    label: String? = null,
    scale: Float = 0.97f,
    haptic: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val f by pressFraction(pressed)
    val haptics = LocalHaptics.current
    this
        .graphicsLayer { val s = 1f - (1f - scale) * f; scaleX = s; scaleY = s }
        .focusRing(interaction, shape)
        .clip(shape)
        .clickable(interaction, indication = null, enabled = enabled, onClickLabel = label, role = role) {
            if (haptic) haptics.light()
            onClick()
        }
}

val CircleShapeTakt = CircleShape
