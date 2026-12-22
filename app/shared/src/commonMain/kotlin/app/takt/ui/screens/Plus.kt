package app.takt.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.takt.domain.model.EventColor
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import app.takt.logic.Plus
import app.takt.platform.StoreProduct
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.art.Tik
import app.takt.ui.components.*
import app.takt.ui.theme.*

/** What Plus brings (PRODUCT.md §3.1), in the order people care about. */
private class Perk(val icon: TaktIcon, val color: EventColor, private val ru: String, private val ruNote: String) {
    val title: String get() = tr(ru)
    val note: String get() = tr(ruNote)
}

private val PERKS = listOf(
    Perk(TaktIcon.Palette, EventColor.Pink, "Все фоны и свои стикеры без счёта", "Твоё фото под днём и сколько угодно картинок"),
    Perk(TaktIcon.Bolt, EventColor.Yellow, "Сезонные костюмы Тика", "Новые к праздникам, накопленные дни остаются"),
    Perk(TaktIcon.Chart, EventColor.Lime, "Статистика за месяц и год", "Сколько сделано, какие дни самые плотные"),
    Perk(TaktIcon.Transcribe, EventColor.Sky, "Итоги встреч без подписи", "Общие итоги уходят без строки «Записано в Такте»"),
)

/** The core that stays free: the whole point of the app works without paying. */
private val FREE = listOf(
    "Голос и текст › план дня, без интернета",
    "Вопрос, когда время уже прошло или неясно",
    "Черновик плана не теряется",
    "Перестройка дня: опаздываю, перерыв, перенести",
    "Напоминания, повторы, сроки",
    "Календарь телефона, резервная копия, .ics",
)

/** Being built for Plus, not in the app yet: said plainly so nobody pays for a promise. */
private val SOON = listOf(
    "Облачный ИИ для трудных фраз — без своего ключа",
    "Синхронизация между iPhone, Android и вебом",
)

/** «Такт Плюс»: what it brings, the three ways to pay, restore and the terms. Prices come from the App Store. */
@Composable
fun PlusScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    LaunchedEffect(Unit) { m.loadPlus() }
    val products = m.plusProducts
    val owns = Plus.owns(m.plusOwned)
    var chosen by remember { mutableStateOf(Plus.YEAR) }
    val pick = products?.firstOrNull { it.id == chosen } ?: products?.firstOrNull()
    ScreenColumn {
        TopBar(tr("Такт Плюс"), m::back)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.card))
                .background(Brush.verticalGradient(listOf(c.cobaltTop, c.cobaltBottom))).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Tik(Modifier.bob(5f).size(150.dp, 144.dp), costume = "crown")
            BasicText(
                if (owns) tr("Плюс включён") else tr("Больше Такта"),
                style = TaktType.h2.copy(color = Color.White, textAlign = TextAlign.Center),
                modifier = Modifier.semantics { heading() },
            )
            BasicText(
                if (owns) tr("Спасибо, что поддерживаешь Такт.") else tr("Календарь, голос и встречи — бесплатно навсегда."),
                style = TaktType.body.copy(color = Color.White.copy(alpha = 0.86f), textAlign = TextAlign.Center),
            )
        }
        Card(padding = 16.dp) {
            PERKS.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(Palette.fill(p.color)), contentAlignment = Alignment.Center) {
                        Icon(p.icon, Palette.deep(p.color), 20.dp)
                    }
                    Column(Modifier.weight(1f)) {
                        BasicText(p.title, style = TaktType.bodyStrong.copy(color = c.ink))
                        BasicText(p.note, style = TaktType.small)
                    }
                }
            }
        }
        Card(padding = 16.dp, gap = 6.dp) {
            BasicText(tr("Бесплатно навсегда"), style = TaktType.bodyStrong.copy(color = c.ink), modifier = Modifier.semantics { heading() })
            FREE.forEach { BasicText("✓ " + tr(it), style = TaktType.small.copy(color = c.ink2)) }
        }
        Card(padding = 16.dp, gap = 6.dp) {
            BasicText(tr("Готовится для Плюса"), style = TaktType.bodyStrong.copy(color = c.ink), modifier = Modifier.semantics { heading() })
            SOON.forEach { BasicText("• " + tr(it), style = TaktType.small.copy(color = c.ink2)) }
            BasicText(tr("Этого ещё нет в приложении. Появится — скажем отдельно."), style = TaktType.small.copy(color = c.muted))
        }
        if (!Plus.ENFORCED) Note(tr("Пока Такт в тесте, всё это открыто бесплатно."), Modifier.padding(horizontal = 4.dp), color = c.ink2)
        if (!owns && products?.isEmpty() != false) Note(
            tr("Планируемая цена: {0} в год или {1} в месяц. Окончательная будет в App Store.", "$19.99", "$2.99"),
            Modifier.padding(horizontal = 4.dp), color = c.ink2,
        )
        when {
            owns -> {}
            products == null -> Note(tr("Загружаю цены…"), Modifier.padding(horizontal = 4.dp))
            products.isEmpty() -> Note(tr("Покупки заработают в версии из App Store."), Modifier.padding(horizontal = 4.dp))
            else -> {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    products.forEach { p -> Offer(p, p.id == pick?.id) { chosen = p.id } }
                }
                PrimaryButton(
                    when {
                        m.plusBusy -> tr("Минутку…")
                        pick != null && pick.trialDays > 0 -> tr("Попробовать {0} бесплатно", Ru.plural(pick.trialDays, Ru.DAYS))
                        else -> tr("Продолжить")
                    },
                    { pick?.let { m.buyPlus(it.id) } },
                    enabled = pick != null && !m.plusBusy,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (m.services.store != null) LinkText(tr("Восстановить покупки")) { m.restorePlus() }
            LinkText(tr("Условия использования")) { m.services.files.openUrl(TERMS) }
        }
        Note(
            tr("Подписка продлевается сама, пока её не отменят не позже чем за сутки до конца периода: Настройки iPhone › Apple ID › Подписки. Оплата — через Apple ID."),
            Modifier.padding(horizontal = 4.dp),
        )
    }
}

private const val TERMS = "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/"

@Composable
private fun Offer(p: StoreProduct, on: Boolean, onPick: () -> Unit) {
    val c = LocalTaktColors.current
    val shape = RoundedCornerShape(Radius.inner)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (on) c.accentSoft else c.card)
            .border(if (on) 2.dp else 1.dp, if (on) c.accent else c.hair, shape)
            .selectable(on, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (on) c.accent else c.hair, CircleShape).background(if (on) c.accent else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { if (on) Icon(TaktIcon.Tick, Color.White, 14.dp) }
        Column(Modifier.weight(1f)) {
            BasicText(
                when (p.period) { "year" -> tr("Год"); "month" -> tr("Месяц"); else -> tr("Навсегда") },
                style = TaktType.bodyStrong.copy(color = if (on) c.accentText else c.ink),
            )
            BasicText(
                when {
                    p.trialDays > 0 -> tr("{0} бесплатно, потом {1}", Ru.plural(p.trialDays, Ru.DAYS), price(p))
                    else -> price(p)
                },
                style = TaktType.small,
            )
            if (p.id == Plus.YEAR && largeText()) Best(Modifier.padding(top = 4.dp))
        }
        if (p.id == Plus.YEAR && !largeText()) Best()
    }
}

@Composable
private fun Best(modifier: Modifier = Modifier) {
    BasicText(
            tr("Выгодно"),
            style = TaktType.smallStrong.copy(color = Palette.onPaint),
            modifier = modifier.clip(CircleShape).background(Palette.fill(EventColor.Lime)).padding(horizontal = 10.dp, vertical = 4.dp),
        )
}

private fun price(p: StoreProduct): String = when (p.period) {
    "year" -> tr("{0} в год", p.price)
    "month" -> tr("{0} в месяц", p.price)
    else -> tr("{0} один раз", p.price)
}

@Composable
private fun LinkText(text: String, onClick: () -> Unit) {
    val c = LocalTaktColors.current
    BasicText(
        text,
        style = TaktType.smallStrong.copy(color = c.accentText),
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 4.dp, vertical = 12.dp),
    )
}
