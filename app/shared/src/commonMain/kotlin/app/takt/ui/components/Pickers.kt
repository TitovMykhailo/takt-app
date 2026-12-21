package app.takt.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import app.takt.domain.time.Days
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.Radius
import app.takt.ui.theme.TaktType
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.DatePeriod

/** What a picker sheet is open for; the editor's date and time fields open these. */
sealed interface Picker {
    data class Date(val value: LocalDate?, val today: LocalDate, val onPick: (LocalDate) -> Unit) : Picker
    data class Time(val value: Int?, val onPick: (Int) -> Unit) : Picker
}

@Composable
fun PickerSheet(p: Picker, keyboardFirst: Boolean, onClose: () -> Unit) = when (p) {
    is Picker.Date -> DateSheet(p, keyboardFirst, onClose)
    is Picker.Time -> TimeSheet(p, keyboardFirst, onClose)
}

/** Quick days first (most dates are this week), then the month to pick anything else. One tap picks and closes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DateSheet(p: Picker.Date, keyboardFirst: Boolean, onClose: () -> Unit) {
    val c = LocalTaktColors.current
    val pick = { d: LocalDate -> p.onPick(d); onClose() }
    var month by remember { mutableStateOf((p.value ?: p.today).let { LocalDate(it.year, it.month, 1) }) }
    BottomSheet(tr("Дата"), onClose, autoFocus = keyboardFirst) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to tr("Сегодня"), 1 to tr("Завтра"), 2 to tr("Послезавтра"), 7 to tr("Через неделю")).forEach { (n, label) ->
                val d = Days.shift(p.today, n)
                PickChip(label, d == p.value) { pick(d) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(Ru.monthYear(month), style = TaktType.h3, modifier = Modifier.weight(1f).semantics { heading() })
            IconButton(TaktIcon.Left, tr("Предыдущий месяц"), { month = LocalDate(month.year, month.month, 1).plus(DatePeriod(months = -1)) }, style = IconStyle.Plain)
            IconButton(TaktIcon.Right, tr("Следующий месяц"), { month = month.plus(DatePeriod(months = 1)) }, style = IconStyle.Plain)
        }
        Row(Modifier.fillMaxWidth()) {
            app.takt.domain.time.Days.weekNames.forEach { name ->
                BasicText(
                    name,
                    style = TaktType.caption.copy(color = c.muted, textAlign = TextAlign.Center), modifier = Modifier.weight(1f),
                )
            }
        }
        val lead = month.dayOfWeek.ordinal
        val days = Days.shift(month.plus(DatePeriod(months = 1)), -1).day
        val cells = List(lead) { null } + (1..days).map { LocalDate(month.year, month.month, it) }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            cells.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    week.forEach { d -> Box(Modifier.weight(1f)) { if (d != null) DayCell(d, d == p.value, d == p.today) { pick(d) } } }
                    repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun DayCell(d: LocalDate, on: Boolean, today: Boolean, onClick: () -> Unit) {
    val c = LocalTaktColors.current
    val shape = CircleShape
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).heightIn(min = 44.dp).clip(shape)
            .background(if (on) c.accent else Color.Transparent)
            .then(if (today && !on) Modifier.border(1.5.dp, c.accent, shape) else Modifier)
            .tactile(shape, label = Ru.weekday(d) + ", " + Ru.dayMonth(d), onClick = onClick)
            .semantics { selected = on },
        contentAlignment = Alignment.Center,
    ) { BasicText(d.day.toString(), style = TaktType.bodyStrong.copy(color = if (on) Color.White else c.ink, textAlign = TextAlign.Center)) }
}

/**
 * Hour, then minutes: two taps for any time on a 5-minute step that people say («в 10», «в 18:30»).
 * The hour row starts at 6; the time shows on top as it changes, «Готово» closes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimeSheet(p: Picker.Time, keyboardFirst: Boolean, onClose: () -> Unit) {
    val c = LocalTaktColors.current
    var hour by remember { mutableStateOf((p.value ?: 9 * 60) / 60) }
    var minute by remember { mutableStateOf(((p.value ?: 9 * 60) % 60).let { it - it % 5 }) }
    BottomSheet(tr("Время"), onClose, autoFocus = keyboardFirst) {
        BasicText(Ru.time(hour * 60 + minute), style = TaktType.metric.copy(color = c.ink), modifier = Modifier.semantics { heading() })
        BasicText(tr("Час"), style = TaktType.label.copy(color = c.ink2))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 6) {
            ((6..23) + (0..5)).forEach { h -> PickChip(h.toString().padStart(2, '0'), h == hour, Modifier.weight(1f)) { hour = h } }
        }
        BasicText(tr("Минуты"), style = TaktType.label.copy(color = c.ink2))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 6) {
            (0 until 60 step 5).forEach { mm -> PickChip(":" + mm.toString().padStart(2, '0'), mm == minute, Modifier.weight(1f)) { minute = mm } }
        }
        PrimaryButton(tr("Готово"), { p.onPick(hour * 60 + minute); onClose() })
    }
}

@Composable
private fun PickChip(label: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalTaktColors.current
    val shape = RoundedCornerShape(Radius.capsule)
    Box(
        modifier.heightIn(min = 44.dp).clip(shape).background(if (on) c.accent else c.sunken)
            .tactile(shape, onClick = onClick).semantics { selected = on }.padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(label, style = TaktType.label.copy(color = if (on) Color.White else c.ink, textAlign = TextAlign.Center), maxLines = 1) }
}
