package app.takt.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.LocalTaktSettings
import app.takt.ui.theme.Radius
import app.takt.ui.theme.TaktType

/** Where a field sits: on the screen, inside a white card, or on a pastel review card. */
enum class FieldSurface { Screen, Card, Paint }

/**
 * The «sunken well» text field, so it can never be mistaken for a card: 56 high, fill `--field`, 1 px line,
 * inner top shadow. Focused, it turns white with a cobalt border and a 4 px ring of 18 % accent.
 */
@Composable
fun TaktTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String?,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    surface: FieldSurface = FieldSurface.Screen,
    textStyle: TextStyle? = null,
    trailing: TaktIcon? = null,
    /** Makes [trailing] a button (the date or time picker); without it the icon is only a hint. */
    onTrailing: (() -> Unit)? = null,
    trailingLabel: String? = null,
    labelColor: Color? = null,
    accessibleLabel: String? = null,
    maxLength: Int = 2000,
    height: Dp = 56.dp,
    /** Hides the text (API keys). */
    secret: Boolean = false,
    /** To put the cursor in the field from outside («Ввести текстом»). */
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
) {
    val c = LocalTaktColors.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val reduce = LocalTaktSettings.current.reduceMotion
    val radius = if (surface == FieldSurface.Screen) Radius.field else Radius.inner
    val shape = RoundedCornerShape(radius)
    val paint = surface == FieldSurface.Paint
    val idle = if (paint) Color.White.copy(alpha = 0.88f) else c.field
    val line = if (paint) Color(0x8C1E293B) else c.fieldLine
    val fill by animateColorAsState(if (focused) (if (paint) Color.White else c.fieldFocus) else idle, if (reduce) snap() else tween(160))
    val border by animateColorAsState(if (focused) c.accent else line, if (reduce) snap() else tween(160))
    val ring by animateDpAsState(if (focused) 4.dp else 0.dp, if (reduce) snap() else tween(160))
    val ink = if (paint) Color(0xFF1E293B) else c.ink
    val style = (textStyle ?: TaktType.field).copy(color = ink)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (label != null) BasicText(label, style = TaktType.label.copy(color = labelColor ?: if (paint) Color(0xFF334155) else c.ink2))
        BasicTextField(
            value = value,
            onValueChange = { if (it.length <= maxLength) onValueChange(it) },
            singleLine = singleLine,
            minLines = minLines,
            textStyle = style,
            cursorBrush = SolidColor(c.accent),
            interactionSource = interaction,
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboardType, autoCorrectEnabled = !secret),
            visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardActions = keyboardActions,
            modifier = Modifier.fillMaxWidth().then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .semantics { if (accessibleLabel != null || label != null) contentDescription = accessibleLabel ?: label!! },
            decorationBox = { inner ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .dropShadow(shape, Shadow(radius = 0.dp, spread = ring, color = c.ring))
                        .clip(shape)
                        .background(fill)
                        .then(if (!focused) Modifier.innerShadow(shape, Shadow(radius = 3.dp, color = c.shadow.copy(alpha = if (c.dark) 0.45f else 0.08f), offset = DpOffset(0.dp, 2.dp))) else Modifier)
                        .border(1.dp, border, shape)
                        .heightIn(min = height)
                        .padding(horizontal = if (paint) 12.dp else 16.dp, vertical = 12.dp),
                    verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) {
                            BasicText(placeholder, style = style.copy(color = if (paint) Color(0xFF54606F) else c.placeholder, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium))
                        }
                        inner()
                    }
                    if (trailing != null && onTrailing != null) Box(
                        Modifier.padding(start = 4.dp).size(44.dp).clip(CircleShape)
                            .tactile(CircleShape, onClick = onTrailing)
                            .semantics { (trailingLabel ?: label)?.let { contentDescription = it } },
                        contentAlignment = Alignment.Center,
                    ) { Icon(trailing, c.accentText, 20.dp) }
                    else if (trailing != null) Icon(trailing, c.muted, 18.dp, Modifier.padding(start = 8.dp))
                }
            },
        )
    }
}

/** Switch 52 × 32: off track #8291A6, on cobalt. The whole row is the target (see [SwitchRow]). */
@Composable
fun TaktSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    val reduce = LocalTaktSettings.current.reduceMotion
    val track by animateColorAsState(if (checked) c.accent else c.switchOff, if (reduce) snap() else tween(180))
    val x by animateDpAsState(if (checked) 22.dp else 2.dp, if (reduce) snap() else tween(180, easing = PressEasing))
    Box(modifier.size(52.dp, 32.dp).clip(CircleShape).background(track)) {
        Box(
            Modifier.offset(x = x, y = 2.dp).size(28.dp)
                .dropShadow(CircleShape, Shadow(radius = 6.dp, color = Color(0x380F172A), offset = DpOffset(0.dp, 2.dp)))
                .clip(CircleShape).background(Color.White),
        )
    }
}

/** A white 56 row with a label and a switch; tapping anywhere toggles. */
@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, flat: Boolean = false, hint: String? = null) {
    val c = LocalTaktColors.current
    val haptics = LocalHaptics.current
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.field)
    // Inside a card the row is flat, as in iOS Settings: no box within a box.
    Row(
        modifier.fillMaxWidth().then(if (flat) Modifier.clip(shape) else Modifier.card(Radius.field))
            .focusRing(interaction, shape)
            .toggleable(checked, interaction, null, role = Role.Switch) { haptics.light(); onChange(it) }
            .heightIn(min = if (flat) 48.dp else 56.dp).padding(start = if (flat) 4.dp else 16.dp, end = if (flat) 0.dp else 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // One short line under the label instead of a paragraph below the row (iOS Settings style).
        if (hint == null) BasicText(label, style = TaktType.bodyStrong.copy(color = c.ink), modifier = Modifier.weight(1f))
        else Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(label, style = TaktType.bodyStrong.copy(color = c.ink))
            BasicText(hint, style = TaktType.small.copy(color = c.muted))
        }
        TaktSwitch(checked)
    }
}

/** Round selection mark 26 (Reminders style), cobalt with a white tick when on. */
@Composable
fun RoundMark(checked: Boolean, modifier: Modifier = Modifier, radio: Boolean = false) {
    val c = LocalTaktColors.current
    val bg = if (checked) c.accent else if (c.dark) c.field else c.card
    Box(
        modifier.size(26.dp).clip(CircleShape).background(bg).border(2.dp, if (checked) c.accent else c.markLine, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked && radio) Box(Modifier.size(12.dp).clip(CircleShape).background(c.card))
        else if (checked) Icon(TaktIcon.Tick, Color.White, 18.dp, strokeWidth = 3.2f)
    }
}

/** A row with a round mark: checkbox or radio semantics, full-width target. */
@Composable
fun MarkRow(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    radio: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val haptics = LocalHaptics.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().sizeIn(minHeight = 52.dp)
            .focusRing(interaction, RoundedCornerShape(Radius.inner))
            .toggleable(checked, interaction, null, role = if (radio) Role.RadioButton else Role.Checkbox) { haptics.light(); onChange(it) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RoundMark(checked, radio = radio)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}
