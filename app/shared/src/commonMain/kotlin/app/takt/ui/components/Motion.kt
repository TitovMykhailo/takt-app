package app.takt.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.takt.ui.theme.LocalTaktSettings
import app.takt.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Gentle floating of Tik and other mascots; still with Reduce Motion. */
fun Modifier.bob(amplitude: Float = 5f, periodMs: Int = 2600): Modifier = composed {
    if (LocalTaktSettings.current.reduceMotion) return@composed this
    val t = rememberInfiniteTransition()
    val v by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(periodMs / 2, easing = FastOutSlowInEasing), RepeatMode.Reverse))
    graphicsLayer { translationY = v * amplitude * density; rotationZ = v * 2.5f }
}

/** Slow breathing scale, e.g. the listening microphone. */
fun Modifier.breathe(active: Boolean, amount: Float = 0.06f): Modifier = composed {
    if (!active || LocalTaktSettings.current.reduceMotion) return@composed this
    val t = rememberInfiniteTransition()
    val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse))
    graphicsLayer { val s = 1f + amount * v; scaleX = s; scaleY = s }
}

/**
 * Entrance of list items: rises 16 dp, scales from 0.94 and fades in, [index] × 45 ms after the others.
 * Runs again when [key] changes (another day). Instant with Reduce Motion.
 */
fun Modifier.appear(index: Int, key: Any?): Modifier = composed {
    if (LocalTaktSettings.current.reduceMotion) return@composed this
    val p = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        delay(index.coerceAtMost(10) * 45L)
        p.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow))
    }
    graphicsLayer {
        val v = p.value
        alpha = v.coerceIn(0f, 1f)
        translationY = (1f - v) * 16.dp.toPx()
        val s = 0.94f + 0.06f * v
        scaleX = s; scaleY = s
    }
}

/** A card that grows or shrinks smoothly when its content changes (an answer arrives, a list opens). */
fun Modifier.smoothSize(): Modifier = composed {
    if (LocalTaktSettings.current.reduceMotion) return@composed this
    animateContentSize(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
}

/** A short bounce whenever [trigger] changes after the first composition (done ticks, recolouring). */
fun Modifier.bounceOn(trigger: Any?, peak: Float = 1.06f): Modifier = composed {
    if (LocalTaktSettings.current.reduceMotion) return@composed this
    val s = remember { Animatable(1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(trigger) {
        if (first) { first = false; return@LaunchedEffect }
        s.animateTo(peak, tween(110))
        s.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessMedium))
    }
    graphicsLayer { scaleX = s.value; scaleY = s.value }
}

/** Number that counts up to [target] when it appears or changes. */
@Composable
fun animatedCount(target: Int): Int {
    if (LocalTaktSettings.current.reduceMotion) return target
    val a = remember { Animatable(0f) }
    LaunchedEffect(target) { a.animateTo(target.toFloat(), tween(700, easing = FastOutSlowInEasing)) }
    return a.value.toInt()
}

/** 0 → 1 once, for charts that grow in. */
@Composable
fun growIn(key: Any?): Float {
    if (LocalTaktSettings.current.reduceMotion) return 1f
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
    return a.value
}

/** Confetti burst from the top centre, played each time [shots] grows. Decorative only. */
@Composable
fun ConfettiBurst(shots: Int, modifier: Modifier = Modifier) {
    if (LocalTaktSettings.current.reduceMotion) return
    val progress = remember { Animatable(1f) }
    // Starts at the current count, so only new cheers play (not the old ones when the screen opens again).
    var played by remember { mutableIntStateOf(shots) }
    LaunchedEffect(shots) {
        if (shots == played) return@LaunchedEffect
        played = shots
        progress.snapTo(0f)
        launch { progress.animateTo(1f, tween(1800, easing = LinearEasing)) }
    }
    val t = progress.value
    if (t >= 1f) return
    val pieces = remember(shots) {
        var seed = shots * 7919 + 13
        fun rnd(): Float { seed = (seed * 1103515245 + 12345) and 0x7fffffff; return (seed % 10000) / 10000f }
        val colors = listOf(Palette.yellow, Palette.lime, Color(0xFF9EC4FF), Color(0xFFFF9FD0), Color(0xFFFFA66E), Color(0xFF8EE6DE), Color(0xFF5B60E6))
        List(90) { i ->
            val angle = (-PI / 2 + (rnd() - 0.5) * PI * 1.1).toFloat()
            Piece(angle, 0.55f + rnd() * 0.75f, rnd() * 360f, (rnd() - 0.5f) * 720f, colors[i % colors.size], i % 3, 5f + rnd() * 5f)
        }
    }
    Canvas(modifier.fillMaxSize().clearAndSetSemantics { }) {
        val origin = Offset(size.width / 2, size.height * 0.32f)
        val reach = size.minDimension * 0.75f
        pieces.forEach { p ->
            val x = origin.x + cos(p.angle) * reach * p.speed * t
            val y = origin.y + sin(p.angle) * reach * p.speed * t + size.height * 0.9f * t * t
            val a = (1f - t).coerceIn(0f, 1f)
            val s = p.size.dp.toPx()
            rotate(p.spin + p.turn * t, Offset(x, y)) {
                when (p.shape) {
                    0 -> drawCircle(p.color.copy(alpha = a), s / 2, Offset(x, y))
                    1 -> drawRoundRect(p.color.copy(alpha = a), Offset(x - s, y - s / 3), Size(2 * s, s * 0.66f), CornerRadius(s / 3))
                    else -> drawRect(p.color.copy(alpha = a), Offset(x - s / 2, y - s / 2), Size(s, s))
                }
            }
        }
    }
}

private class Piece(val angle: Float, val speed: Float, val spin: Float, val turn: Float, val color: Color, val shape: Int, val size: Float)
