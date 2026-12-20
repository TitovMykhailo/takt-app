package app.takt.ui.screens

import app.takt.domain.text.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.takt.domain.text.Ru
import app.takt.logic.Stats
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.art.Tik
import app.takt.ui.art.TikCostumes
import app.takt.ui.components.*
import app.takt.ui.theme.*

/** «Тик и серии»: the streak, the best one, and Tik's wardrobe — costumes won with days in a row. */
@Composable
fun TikScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val s = data.settings
    val streak = Stats.streak(data.events, m.today)
    val best = maxOf(Stats.bestStreak(data.events, m.today), streak)
    val next = TikCostumes.all.firstOrNull { it.key !in s.tikUnlocked }
    ScreenColumn {
        TopBar(tr("Тик и награды"), m::back)
        Column(
            Modifier.fillMaxWidth().card(color = Palette.yellow).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Tik(Modifier.bob(5f).size(180.dp, 172.dp))
            BasicText(
                if (streak > 0) Ru.plural(streak, Ru.DAYS).replaceFirstChar { it.uppercase() } + tr(" подряд") else tr("Серия начнётся с первого дела"),
                style = TaktType.h2.copy(color = Palette.onPaint, textAlign = TextAlign.Center),
            )
            BasicText(
                if (best > 0) tr("Лучшая серия: ") + Ru.plural(best, Ru.DAYS) else tr("Отмечай хотя бы одно дело в день"),
                style = TaktType.bodyStrong.copy(color = Palette.onPaint2, textAlign = TextAlign.Center),
            )
        }
        if (next != null) Card(padding = 16.dp) {
            // Large text: the count goes under the name, so no word breaks in the middle.
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(tr("Следующий: «{0}»", next.name), style = TaktType.h3)
                BasicText(tr("{0} из {1}", minOf(streak, next.days), next.days), style = TaktType.smallStrong.copy(color = c.accentText), modifier = Modifier.align(Alignment.CenterVertically))
            }
            Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(c.sunken).semantics { contentDescription = tr("Прогресс до костюма {0}: {1} из {2}", next.name, minOf(streak, next.days), next.days) }) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(minOf(1f, streak.toFloat() / next.days)).clip(CircleShape).background(c.accent))
            }
            Disclosure(tr("Что такое серия")) { Note(tr("Серия — дни, когда сделано хотя бы одно дело. Один день отдыха её не прерывает, костюмы остаются навсегда.")) }
        }
        Card(padding = 16.dp) {
            CardTitle(tr("Гардероб"))
            val items = listOf(TikCostumes.Costume("", "Без костюма", 0)) + TikCostumes.all
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items.chunked(if (largeText()) 1 else 2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { k ->
                            val open = k.key.isEmpty() || k.key in s.tikUnlocked
                            val on = s.tikCostume == k.key
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(Radius.inner))
                                    .background(if (on) c.accentSoft else c.sunken)
                                    .border(if (on) 2.dp else 0.dp, if (on) c.accent else Color.Transparent, RoundedCornerShape(Radius.inner))
                                    .selectable(on, enabled = open, role = Role.RadioButton) { m.setCostume(k.key) }
                                    .semantics { if (!open) stateDescription = tr("Откроется за {0} подряд", Ru.plural(k.days, Ru.DAYS)) }
                                    .padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Tik(Modifier.size(84.dp).alpha(if (open) 1f else 0.35f), face = true, costume = k.key)
                                    if (!open) Box(Modifier.size(36.dp).clip(CircleShape).background(c.card), contentAlignment = Alignment.Center) { Icon(TaktIcon.Lock, c.ink2, 18.dp) }
                                }
                                BasicText(k.name, style = TaktType.label.copy(color = if (on) c.accentText else c.ink, textAlign = TextAlign.Center))
                                if (!open) BasicText(tr("{0} дн. подряд", k.days), style = TaktType.small.copy(textAlign = TextAlign.Center))
                            }
                        }
                        if (pair.size == 1 && !largeText()) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
