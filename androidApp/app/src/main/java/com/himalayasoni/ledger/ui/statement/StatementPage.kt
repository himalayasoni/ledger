package com.himalayasoni.ledger.ui.statement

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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.himalayasoni.ledger.core.money.formatRupees
import com.himalayasoni.ledger.core.statement.CategorySource
import com.himalayasoni.ledger.core.statement.ImportRow
import com.himalayasoni.ledger.core.statement.RowKind
import com.himalayasoni.ledger.core.statement.RowStatus
import com.himalayasoni.ledger.ui.components.FieldLabel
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
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/**
 * The review page for a list of payments read off screenshots: every row on one screen, ticked if it should be
 * added. Tap a row to rename it or pick its category (the other rows from that merchant follow). Rows already in
 * Ledger, and refunds that cancel out, are listed below and left unticked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatementPage(
    s: StatementUiState,
    actions: StatementActions,
    onDone: (Undoable) -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    val c = LocalLedgerColors.current
    val review = s.rows.filter { it.status == RowStatus.NEW || it.status == RowStatus.MONEY_BACK }.sortedByDescending { it.row.date }
    val already = s.rows.filter { it.status == RowStatus.LOGGED || it.status == RowStatus.IMPORTED }.sortedByDescending { it.row.date }
    val left = s.rows.filter { it.status == RowStatus.CANCELLED || it.status == RowStatus.NO_MATCH }.sortedByDescending { it.row.date }
    Box(
        Modifier.fillMaxSize().background(c.surface).windowInsetsPadding(WindowInsets.statusBars)
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).imePadding().padding(horizontal = 16.dp)) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.title, style = LedgerType.title, color = c.ink)
                    Text(
                        listOfNotNull(s.period, "${s.rows.size} found").joinToString(" · "),
                        style = LedgerType.small, color = c.ink2,
                    )
                }
                SquareIconButton(LedgerIcons.Close, "Cancel") { actions.cancel() }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!s.upi) item { CardPicker(s, actions) }
                item {
                    Text(
                        buildList {
                            add("${s.addCount} to add")
                            if (s.moneyBackCount > 0) add("${s.moneyBackCount} money back")
                            if (s.alreadyCount > 0) add("${s.alreadyCount} already in Ledger")
                            if (s.uncategorised > 0) add("${s.uncategorised} without a category")
                        }.joinToString(" · "),
                        style = LedgerType.small, fontWeight = FontWeight.SemiBold, color = c.ink2,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                }
                if (review.isNotEmpty()) item { Section("To add") }
                items(review, key = { it.index }) { RowItem(it, s, actions) }
                if (already.isNotEmpty()) item { Section("Already in Ledger") }
                items(already, key = { it.index }) { RowItem(it, s, actions) }
                if (left.isNotEmpty()) item { Section("Left out") }
                items(left, key = { it.index }) { RowItem(it, s, actions) }
                if (s.readText.isNotEmpty()) item { ReadText(s.readText) }
                item { Spacer(Modifier.height(12.dp)) }
            }
            val label = when {
                s.busy -> "Adding…"
                s.needsCard -> "Pick the card first"
                s.addCount == 0 && s.moneyBackCount == 0 -> "Nothing ticked"
                else -> "Add ${s.addCount} entr${if (s.addCount == 1) "y" else "ies"}" + if (s.moneyBackCount > 0) " + ${s.moneyBackCount} money back" else ""
            }
            PrimaryButton(
                label, Modifier.padding(vertical = 10.dp),
                enabled = !s.busy && !s.needsCard && (s.addCount + s.moneyBackCount) > 0,
            ) { actions.addAll(onDone) }
        }
    }
}

@Composable
private fun Section(title: String) =
    FieldLabel(title, Modifier.padding(top = 14.dp))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardPicker(s: StatementUiState, actions: StatementActions) {
    var adding by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    Column(Modifier.padding(top = 12.dp)) {
        FieldLabel("Which card is this?")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (s.cards + listOfNotNull(s.card.takeIf { it.isNotBlank() && s.cards.none { c -> c.equals(it, true) } })).forEach { name ->
                LedgerChip(name, s.card.equals(name, true)) { actions.setCard(name) }
            }
            if (!adding) LedgerChip("+ New card") { adding = true }
        }
        if (adding) LedgerTextField(
            typed, { typed = it; actions.setCard(it) }, placeholder = "Card name, e.g. SBI",
            modifier = Modifier.padding(top = 8.dp).fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RowItem(r: ImportRow, s: StatementUiState, actions: StatementActions) {
    val c = LocalLedgerColors.current
    val open = s.open == r.index
    val spend = r.kind == RowKind.SPEND || r.kind == RowKind.FEE
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (open) c.surface2 else c.surface)
            .pressable(onClick = { actions.open(r.index) }).padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            // the tick: in or out
            Box(
                Modifier.padding(top = 2.dp).size(24.dp).clip(RoundedCornerShape(7.dp))
                    .background(if (r.include) c.deep else c.surface)
                    .border(1.5.dp, if (r.include) c.deep else c.line, RoundedCornerShape(7.dp))
                    .pressable(onClick = { actions.toggle(r.index) }),
                Alignment.Center,
            ) { if (r.include) Icon(LedgerIcons.Check, "Added", tint = c.accent, modifier = Modifier.size(15.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        r.name, style = LedgerType.body, fontWeight = FontWeight.SemiBold,
                        color = if (r.include) c.ink else c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    // money in shows "+" in green; a card bill paid is neither spending nor income, so it stays plain
                    val moneyIn = r.row.credit && r.kind != RowKind.PAYMENT
                    Text(
                        (if (moneyIn) "+" else "") + formatRupees(r.row.amount) + if (r.row.unsure) " ?" else "",
                        style = LedgerType.body, fontWeight = FontWeight.Bold,
                        color = if (moneyIn) c.income else if (r.include) c.ink else c.ink2,
                    )
                }
                Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        listOfNotNull(r.row.date.format(DAY), r.row.time.ifBlank { null }).joinToString(", "),
                        style = LedgerType.small, color = c.ink2,
                    )
                    if (spend) {
                        Text("  ·  ", style = LedgerType.small, color = c.ink2)
                        if (r.category.isBlank()) Text(
                            if (r.suggestions.isEmpty()) "Pick a category"
                            else "Pick: usually " + r.suggestions.take(2).joinToString(" or ") { s.shows(it) },
                            style = LedgerType.small, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        else {
                            Box(Modifier.size(8.dp).clip(RoundedCornerShape(999.dp)).background(categoryColor(s.shows(r.category))))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                s.shows(r.category) + if (r.categorySource == CategorySource.GUESS) " (guess)" else "",
                                style = LedgerType.small, color = if (r.categorySource == CategorySource.GUESS) c.ink2 else c.ink,
                                fontWeight = if (r.categorySource == CategorySource.GUESS) FontWeight.Normal else FontWeight.SemiBold,
                            )
                        }
                    }
                    if (r.row.emi) Text("  ·  EMI", style = LedgerType.small, color = c.ink2)
                }
                if (r.withPeople.isNotEmpty() && spend) Text(
                    "Shared with ${r.withPeople.joinToString(", ")} · your share ${formatRupees(r.row.amount / (r.withPeople.size + 1))}",
                    style = LedgerType.small, color = c.ink2, modifier = Modifier.padding(top = 3.dp),
                )
                if (r.comment.isNotBlank()) Text("“${r.comment.trim()}”", style = LedgerType.small, color = c.ink, modifier = Modifier.padding(top = 3.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (r.row.unsure) Text(
                    "Check the amount: the ₹ may have been read as a digit. Untick it if it's wrong.",
                    style = LedgerType.small, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.padding(top = 3.dp),
                )
                status(r)?.let { Text(it, style = LedgerType.small, color = c.ink2, modifier = Modifier.padding(top = 3.dp)) }
            }
        }
        if (open) Column(Modifier.padding(start = 36.dp, top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LedgerTextField(r.name, { actions.rename(r.index, it) }, placeholder = "Name", modifier = Modifier.fillMaxWidth())
            // the categories you've used for this shop first, then the rest
            if (spend) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val usual = r.suggestions.filter { u -> s.categories.any { it.equals(u, true) } }
                (usual + s.categories.filter { cat -> usual.none { it.equals(cat, true) } }).forEach { cat ->
                    LedgerChip(cat, r.category.equals(cat, true), swatch = categoryColor(cat)) { actions.setCategory(r.index, cat) }
                }
            }
            // the same shop's other rows: changed only when you ask (a shop can be for anything)
            val shop = shopName(r)
            val others = s.rows.count { it.key == r.key && it.kind == r.kind && it.index != r.index && it.include &&
                (!it.category.equals(r.category, true) || it.name != r.name) }
            if (spend && others > 0 && (r.category.isNotBlank() || r.name != shop)) Text(
                "Use this for the other $others $shop payment${if (others == 1) "" else "s"} too",
                style = LedgerType.small, fontWeight = FontWeight.Bold, color = c.ink,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(c.accentSoft)
                    .pressable(onClick = { actions.copyToSameShop(r.index) }).padding(horizontal = 12.dp, vertical = 8.dp),
            )
            LedgerTextField(r.comment, { actions.setComment(r.index, it) }, placeholder = "Add a comment", modifier = Modifier.fillMaxWidth())
            if (spend) SharedWith(r, s, actions)
            Text("Printed as “${r.row.raw}”", style = LedgerType.small, color = c.ink2)
            if (spend) Text("The name and category here are for this payment only.", style = LedgerType.small, color = c.ink2)
        }
    }
}

/**
 * "Shared with": hidden behind a small link until you want it, so the row stays clean. Your recent people are
 * one tap; anyone else can be typed (comma between names).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SharedWith(r: ImportRow, s: StatementUiState, actions: StatementActions) {
    val c = LocalLedgerColors.current
    var shown by remember(r.index) { mutableStateOf(r.withPeople.isNotEmpty()) }
    if (!shown) {
        Text(
            "+ Shared with someone", style = LedgerType.small, fontWeight = FontWeight.Bold, color = c.ink,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).pressable(onClick = { shown = true }).padding(vertical = 4.dp),
        )
        return
    }
    // Everyone on this payment is a chip: your recent people, plus anyone you add by name (added ones show ticked).
    // A typed name joins with "Add" or the keyboard's Done; a comma adds several at once.
    var typed by remember(r.index) { mutableStateOf("") }
    val picked = r.withPeople
    fun add() {
        val names = typed.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (names.isEmpty()) return
        actions.setPeople(r.index, (picked + names).distinctBy { it.lowercase() }); typed = ""
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel("Shared with (you're in it too)", Modifier.padding(top = 2.dp))
        val everyone = (s.people + picked).distinctBy { it.lowercase() }
        if (everyone.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            everyone.forEach { name ->
                val on = picked.any { it.equals(name, true) }
                LedgerChip(name, on) {
                    actions.setPeople(r.index, if (on) picked.filterNot { it.equals(name, true) } else picked + name)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            LedgerTextField(
                typed, { typed = it },
                placeholder = if (everyone.isEmpty()) "Their name" else "Someone else? Their name",
                imeAction = androidx.compose.ui.text.input.ImeAction.Done, onDone = ::add,
                modifier = Modifier.weight(1f),
            )
            if (typed.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "Add", style = LedgerType.body, fontWeight = FontWeight.Bold, color = c.accentInk,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(c.accent).pressable(onClick = ::add)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

/** "Show what Ledger read": the text as recognised, line by line, to see (and report) where a misread came from. */
@Composable
private fun ReadText(lines: List<String>) {
    val c = LocalLedgerColors.current
    var shown by remember { mutableStateOf(false) }
    Column(Modifier.padding(top = 18.dp)) {
        Text(
            if (shown) "Hide what Ledger read" else "Something read wrong? Show what Ledger read",
            style = LedgerType.small, fontWeight = FontWeight.Bold, color = c.ink2,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).pressable(onClick = { shown = !shown }).padding(vertical = 6.dp),
        )
        if (shown) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface2).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            lines.forEach { Text(it, style = LedgerType.small, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = c.ink) }
        }
    }
}

/** The line under a row saying what Ledger will do with it. */
private fun status(r: ImportRow): String? = when (r.status) {
    RowStatus.LOGGED -> "Already logged: ${r.matchText}"
    RowStatus.IMPORTED -> "Added from a statement before: ${r.matchText}"
    RowStatus.CANCELLED -> "Cancels out: ${r.matchText}"
    RowStatus.MONEY_BACK -> "Money back on ${r.matchText}"
    RowStatus.NO_MATCH -> if (r.kind == RowKind.FEE_CREDIT) "A card fee given back: usually not worth logging" else "Refund: no matching spend found. Tick to log it as money received."
    RowStatus.NEW -> when (r.kind) {
        RowKind.PAYMENT -> "Your card bill, paid"
        RowKind.CASHBACK -> "Cashback: logged as received"
        RowKind.FEE -> "A card fee or tax"
        RowKind.INCOMING -> "Money received"
        else -> if (r.row.tag.isNotBlank() && r.categorySource != CategorySource.YOU) "${r.row.tag} on the app" else null
    }
}

/**
 * A locked statement PDF: asks for its password. Banks set it (often from your name and date of birth); Ledger
 * can remember it on this phone, so next month's statement opens by itself.
 */
@Composable
fun LockedPdfPage(locked: PendingImport.Locked, onOpen: (password: String, remember: Boolean) -> Unit, onCancel: () -> Unit) {
    val c = LocalLedgerColors.current
    var password by remember { mutableStateOf("") }
    var keep by remember { mutableStateOf(true) }
    Box(
        Modifier.fillMaxSize().background(c.surface).windowInsetsPadding(WindowInsets.statusBars)
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Statement PDF", style = LedgerType.title, color = c.ink, modifier = Modifier.weight(1f))
                SquareIconButton(LedgerIcons.Close, "Cancel") { onCancel() }
            }
            if (locked.problem != null) {
                Text(locked.problem, style = LedgerType.body, color = c.ink)
                return@Column
            }
            Text("This PDF is locked. Type the password your bank gave it.", style = LedgerType.body, color = c.ink)
            LedgerTextField(
                password, { password = it }, placeholder = "Password",
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, hidden = true, modifier = Modifier.fillMaxWidth(),
            )
            if (locked.wrong) Text("That password didn't open it. Try again.", style = LedgerType.small, fontWeight = FontWeight.SemiBold, color = c.spent)
            com.himalayasoni.ledger.ui.components.CheckRow("Remember it on this phone (never synced)", keep) { keep = it }
            Spacer(Modifier.weight(1f))
            PrimaryButton(
                if (locked.busy) "Reading…" else "Open", Modifier.padding(vertical = 10.dp),
                enabled = password.isNotBlank() && !locked.busy,
            ) { onOpen(password, keep) }
        }
    }
}
