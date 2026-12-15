package com.himalayasoni.ledger.ui.order

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.himalayasoni.ledger.ui.components.FieldLabel
import com.himalayasoni.ledger.ui.components.Hairline
import com.himalayasoni.ledger.ui.components.LedgerChip
import com.himalayasoni.ledger.ui.components.LedgerIcons
import com.himalayasoni.ledger.ui.components.LedgerTextField
import com.himalayasoni.ledger.ui.components.PrimaryButton
import com.himalayasoni.ledger.ui.components.SquareIconButton
import com.himalayasoni.ledger.ui.components.pressable
import com.himalayasoni.ledger.ui.people.Undoable
import com.himalayasoni.ledger.ui.theme.LedgerType
import com.himalayasoni.ledger.ui.theme.LocalLedgerColors
import com.himalayasoni.ledger.ui.theme.categoryColor

/**
 * An order read off screenshots: its items and bill, which payment it goes on, and what each item counts as.
 * Items take the order's category unless you give one its own (tap it); items in two categories split the payment.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OrderPage(s: OrderUiState, actions: OrderActions, onDone: (Undoable) -> Unit) {
    val c = LocalLedgerColors.current
    Box(
        Modifier.fillMaxSize().background(c.surface).windowInsetsPadding(WindowInsets.statusBars)
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).imePadding().padding(horizontal = 16.dp)) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.title, style = LedgerType.title, color = c.ink)
                    Text(listOfNotNull(s.subtitle, s.position).joinToString(" · "), style = LedgerType.small, color = c.ink2)
                }
                SquareIconButton(LedgerIcons.Close, "Cancel") { actions.cancel() }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                item { Check(s) }
                item { Payment(s, actions) }
                item {
                    Column(Modifier.padding(top = 16.dp)) {
                        FieldLabel("Category")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            s.categories.forEach { cat -> LedgerChip(cat, s.category.equals(cat, true), swatch = categoryColor(cat)) { actions.setCategory(cat) } }
                        }
                        Text("For every item, unless you tap one to give it its own.", style = LedgerType.small, color = c.ink2, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                item { FieldLabel("${s.items.size} item${if (s.items.size == 1) "" else "s"}", Modifier.padding(top = 18.dp)) }
                items(s.items, key = { it.index }) { ItemRow(it, s, actions) }
                item { Bill(s) }
                s.split?.let { item { Text(it, style = LedgerType.small, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.padding(top = 10.dp)) } }
                item { Spacer(Modifier.height(12.dp)) }
            }
            val label = when {
                s.busy -> "Saving…"
                s.needsCategory -> "Pick a category first"
                s.already -> "Update the items"
                s.chosen == null -> "Add the payment"
                else -> "Add to this payment"
            }
            PrimaryButton(label, Modifier.padding(top = 10.dp), enabled = !s.busy && !s.needsCategory) { actions.save(onDone) }
            if (s.position != null) Text(
                "Skip this order", style = LedgerType.body, fontWeight = FontWeight.SemiBold, color = c.ink2,
                modifier = Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(10.dp))
                    .pressable(onClick = { actions.skip() }).padding(horizontal = 14.dp, vertical = 10.dp),
            ) else Spacer(Modifier.height(10.dp))
        }
    }
}

/** Whether the items and fees add up to the bill: the reading checks itself. */
@Composable
private fun Check(s: OrderUiState) {
    val c = LocalLedgerColors.current
    Row(
        Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (s.checkOk) c.income.copy(alpha = 0.12f) else c.accentSoft).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (s.checkOk) Icon(LedgerIcons.Check, null, tint = c.income, modifier = Modifier.size(16.dp).padding(end = 0.dp))
        if (s.checkOk) Spacer(Modifier.width(8.dp))
        Text(s.check, style = LedgerType.small, fontWeight = FontWeight.SemiBold, color = if (s.checkOk) c.income else c.ink)
    }
}

/** Which payment this order goes on: the one already logged (from Paytm, the card statement, or by hand), or a new one. */
@Composable
private fun Payment(s: OrderUiState, actions: OrderActions) {
    val c = LocalLedgerColors.current
    Column(Modifier.padding(top = 16.dp)) {
        FieldLabel(if (s.already) "Added before to" else "Goes on")
        s.choices.forEach { p ->
            val on = p.id == s.chosen
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (on) c.surface2 else c.surface)
                    .border(1.dp, if (on) c.ink else c.line, RoundedCornerShape(12.dp))
                    .pressable(shrink = false, onClick = { actions.choose(p.id) }).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(18.dp).clip(CircleShape).border(2.dp, if (on) c.ink else c.line, CircleShape), Alignment.Center) {
                    if (on) Box(Modifier.size(9.dp).clip(CircleShape).background(c.ink))
                }
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(p.title, style = LedgerType.body, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(p.detail, style = LedgerType.small, color = c.ink2)
                }
            }
        }
        if (s.chosen == null) LedgerTextField(
            s.name, { actions.rename(it) }, placeholder = "What was it? e.g. Zepto",
            modifier = Modifier.padding(top = 6.dp).fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemRow(it: OrderItemUi, s: OrderUiState, actions: OrderActions) {
    val c = LocalLedgerColors.current
    val open = s.open == it.index
    val own = !it.category.equals(s.category, true)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (open) c.surface2 else c.surface)
            .pressable(shrink = false, onClick = { actions.open(it.index) }).padding(horizontal = 8.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(it.name + if (it.cut) "…" else "", style = LedgerType.body, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (it.detail.isNotBlank()) Text(it.detail + "  ·  ", style = LedgerType.small, color = c.ink2)
                    when {
                        it.category.isBlank() -> Text("Pick a category", style = LedgerType.small, fontWeight = FontWeight.SemiBold, color = c.spent)
                        else -> {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(categoryColor(it.category)))
                            Text(
                                " " + s.shows(it.category) + if (it.guessed) " (guess)" else "",
                                style = LedgerType.small, fontWeight = if (own) FontWeight.Bold else FontWeight.Normal, color = if (own) c.ink else c.ink2,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(it.amount, style = LedgerType.amount, color = if (it.unsure) c.spent else c.ink)
                it.mrp?.let { m -> Text(m, style = LedgerType.small, color = c.ink2, textDecoration = TextDecoration.LineThrough) }
                if (it.unsure) Text("check", style = LedgerType.small, fontWeight = FontWeight.Bold, color = c.spent)
            }
        }
        if (open) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            // a price read wrong: type it as the app shows it
            var typed by androidx.compose.runtime.saveable.rememberSaveable(it.index) {
                androidx.compose.runtime.mutableStateOf(if (it.value == Math.floor(it.value)) it.value.toLong().toString() else it.value.toString())
            }
            Text("Price ₹", style = LedgerType.small, fontWeight = FontWeight.SemiBold, color = c.ink2)
            Spacer(Modifier.width(8.dp))
            LedgerTextField(
                typed, { v -> typed = v.filter { ch -> ch.isDigit() || ch == '.' }; typed.toDoubleOrNull()?.takeIf { a -> a > 0 }?.let { a -> actions.setItemAmount(it.index, a) } },
                placeholder = "0", modifier = Modifier.width(120.dp), keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal,
            )
        }
        if (open) FlowRow(
            Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            s.categories.forEach { cat -> LedgerChip(cat, it.category.equals(cat, true), swatch = categoryColor(cat)) { actions.setItemCategory(it.index, cat) } }
        }
    }
}

/** The bill's other lines and the total. */
@Composable
private fun Bill(s: OrderUiState) {
    val c = LocalLedgerColors.current
    Column(Modifier.padding(top = 8.dp)) {
        Hairline()
        s.charges.forEach { (label, amount) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                Text(label, style = LedgerType.small, color = c.ink2, modifier = Modifier.weight(1f))
                Text(amount, style = LedgerType.small, color = if (amount.startsWith("−")) c.income else c.ink2)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text("Paid", style = LedgerType.body, fontWeight = FontWeight.Bold, color = c.ink, modifier = Modifier.weight(1f))
            Text(s.total, style = LedgerType.amount, color = c.ink)
        }
    }
}
