package com.himalayasoni.ledger.ui.statement

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.himalayasoni.ledger.core.data.EntryRepository
import com.himalayasoni.ledger.core.data.SettingsRepository
import com.himalayasoni.ledger.core.domain.allCategories
import com.himalayasoni.ledger.core.domain.cardNames
import com.himalayasoni.ledger.core.domain.newEntryId
import com.himalayasoni.ledger.core.domain.recentPeople
import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.EntryType
import com.himalayasoni.ledger.core.statement.ImportRow
import com.himalayasoni.ledger.core.statement.CategorySource
import com.himalayasoni.ledger.core.statement.RowStatus
import com.himalayasoni.ledger.core.statement.ScanSource
import com.himalayasoni.ledger.core.statement.StatementScan
import com.himalayasoni.ledger.core.statement.applyTo
import com.himalayasoni.ledger.core.statement.planImport
import com.himalayasoni.ledger.core.statement.toEntry
import com.himalayasoni.ledger.ui.people.Undoable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A list of payments read off screenshots, waiting for you to review it. Set by the quick add pop-up when what
 * you shared turns out to be a list; the app shows the review page while it's set. Lives in memory only:
 * nothing from a statement is kept until you add it.
 */
object PendingImport {
    private val _scan = MutableStateFlow<StatementScan?>(null)
    val scan: StateFlow<StatementScan?> = _scan.asStateFlow()
    fun start(scan: StatementScan) { _locked.value = null; _scan.value = scan }
    fun clear() { _scan.value = null; _locked.value = null }

    /** A statement PDF waiting for its password (the file is a copy in Ledger's cache). */
    data class Locked(val file: java.io.File, val wrong: Boolean = false, val busy: Boolean = false, val problem: String? = null)
    private val _locked = MutableStateFlow<Locked?>(null)
    val locked: StateFlow<Locked?> = _locked.asStateFlow()
    fun lock(file: java.io.File) { _scan.value = null; _locked.value = Locked(file) }
    fun updateLocked(change: (Locked) -> Locked) { _locked.value = _locked.value?.let(change) }
}

/** Your changes to a row on the review page. [byHand]: you typed it here, so a same-merchant change elsewhere leaves it alone. */
private data class RowEdit(
    val include: Boolean? = null,
    val name: String? = null, val nameByHand: Boolean = false,
    val category: String? = null, val categoryByHand: Boolean = false,
    val comment: String? = null,
    val people: List<String>? = null,
)

data class StatementUiState(
    val title: String,                 // "Card statement", "Paytm history"
    val period: String?,               // "8 Oct – 7 Nov 2026"
    val upi: Boolean,                  // a payment app's history: no card to pick
    val card: String,
    val cards: List<String>,
    val categories: List<String>,
    val rows: List<ImportRow>,
    val open: Int? = null,             // the row being edited
    val busy: Boolean = false,
    val hidden: Set<String> = emptySet(), // private categories while locked (lower case): shown as "Private"
    val people: List<String> = emptyList(), // people you've shared with lately: one-tap picks
    val readText: List<String> = emptyList(), // the text as read off the screenshots, to check a misread
) {
    fun shows(category: String): String = if (category.lowercase() in hidden) "Private" else category
    private val adding get() = rows.filter { it.include }
    val addCount: Int get() = adding.count { it.status != RowStatus.MONEY_BACK }
    val moneyBackCount: Int get() = adding.count { it.status == RowStatus.MONEY_BACK }
    val alreadyCount: Int get() = rows.count { it.status == RowStatus.LOGGED || it.status == RowStatus.IMPORTED }
    val needsCard: Boolean get() = !upi && card.isBlank() && adding.isNotEmpty()
    val uncategorised: Int get() = adding.count { it.category.isBlank() && it.kind.name.let { k -> k == "SPEND" || k == "FEE" } }
}

/** What the review page can do (an interface, so the page can be drawn in screenshot tests without a ViewModel). */
interface StatementActions {
    fun toggle(index: Int) {}
    fun open(index: Int?) {}
    fun rename(index: Int, name: String) {}
    fun setCategory(index: Int, category: String) {}
    /** Give this row's category to the other rows from the same merchant (only when you ask: a shop can be for anything). */
    fun categoryToSame(index: Int) {}
    fun setCard(card: String) {}
    fun setComment(index: Int, comment: String) {}
    /** Shared with these people (you're in it too); empty: just you. */
    fun setPeople(index: Int, people: List<String>) {}
    fun addAll(onDone: (Undoable) -> Unit) {}
    fun cancel() {}
}

/**
 * Plans the import (core's planImport: what's new, what you logged already, refunds, card bill) and keeps your
 * edits on top of the plan, so the plan can be redone when you pick another card without losing them.
 * Naming or categorising one row does the same for the other rows from that merchant that you haven't
 * touched: set Zepto once, every Zepto row follows.
 */
class StatementViewModel(
    private val repository: EntryRepository,
    settings: SettingsRepository,
) : ViewModel(), StatementActions {
    private val edits = MutableStateFlow<Map<Int, RowEdit>>(emptyMap())
    private val card = MutableStateFlow<String?>(null)
    private val opened = MutableStateFlow<Int?>(null)
    private val busy = MutableStateFlow(false)
    private val all = repository.observeEntries()

    private data class Inputs(
        val scan: StatementScan?, val entries: List<Entry>, val cats: List<String>, val cards: List<String>, val hidden: Set<String>, val people: List<String>,
    )

    private val privacy = combine(settings.privateCategories, settings.showPrivate) { p, show -> if (show) emptySet() else p.map { it.lowercase() }.toSet() }

    // all your entries (private ones too: a private spend you logged is still "already logged")
    private val inputs = combine(
        PendingImport.scan, all, combine(settings.customCategories, settings.removedCategories, ::Pair), settings.cardSettings, privacy,
    ) { scan, entries, (custom, removed), cardSettings, hidden ->
        Inputs(
            scan, entries, entries.allCategories(custom, removed, emptySet()), entries.cardNames(cardSettings.map { it.name }), hidden,
            entries.recentPeople(8),
        )
    }

    val state: StateFlow<StatementUiState?> = combine(inputs, edits, card, opened, busy) { inp, ed, chosen, open, isBusy ->
        val scan = inp.scan ?: return@combine null
        val upi = scan.source == ScanSource.UPI
        // the card: the one you picked, else the card you used last
        val c = if (upi) "" else chosen ?: inp.entries.filter { !it.deleted && it.card.isNotBlank() }.maxByOrNull { it.updatedAt }?.card ?: inp.cards.firstOrNull().orEmpty()
        val rows = planImport(scan, inp.entries, c, inp.cats).map { r ->
            val e = ed[r.index] ?: return@map r
            r.copy(
                include = e.include ?: r.include,
                name = e.name ?: r.name,
                category = e.category ?: r.category,
                categorySource = if (e.category != null) CategorySource.YOU else r.categorySource,
                comment = e.comment ?: r.comment,
                withPeople = e.people ?: r.withPeople,
            )
        }
        val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        val period = when {
            scan.periodStart != null && scan.periodEnd != null -> "${scan.periodStart!!.format(fmt)} – ${scan.periodEnd!!.format(fmt)} ${scan.periodEnd!!.year}"
            scan.rows.isNotEmpty() -> "${scan.rows.minOf { it.date }.format(fmt)} – ${scan.rows.maxOf { it.date }.format(fmt)}"
            else -> null
        }
        StatementUiState(
            title = if (upi) "${scan.app ?: "Payment"} history" else "Card statement",
            period = period, upi = upi, card = c, cards = inp.cards, rows = rows, open = open, busy = isBusy,
            categories = inp.cats.filter { it.lowercase() !in inp.hidden }, hidden = inp.hidden, people = inp.people, readText = scan.text,
        )
    }.let { flow ->
        val out = MutableStateFlow<StatementUiState?>(null)
        viewModelScope.launch {
            // a new statement starts with no edits
            var last: StatementScan? = null
            PendingImport.scan.collect { s -> if (s !== last) { last = s; edits.value = emptyMap(); card.value = null; opened.value = null } }
        }
        viewModelScope.launch { flow.collect { out.value = it } }
        out.asStateFlow()
    }

    override fun toggle(index: Int) {
        val now = state.value?.rows?.firstOrNull { it.index == index }?.include ?: return
        edits.update { it + (index to (it[index] ?: RowEdit()).copy(include = !now)) }
    }

    override fun open(index: Int?) { opened.value = if (opened.value == index) null else index }

    override fun rename(index: Int, name: String) = spread(index) { e, mine -> if (mine || !e.nameByHand) e.copy(name = name, nameByHand = mine || e.nameByHand) else e }

    // a category is about this one payment: the same shop can be groceries today and a gift tomorrow
    override fun setCategory(index: Int, category: String) =
        edits.update { it + (index to (it[index] ?: RowEdit()).copy(category = category, categoryByHand = true)) }

    override fun categoryToSame(index: Int) {
        val rows = state.value?.rows ?: return
        val me = rows.firstOrNull { it.index == index } ?: return
        if (me.category.isBlank()) return
        edits.update { m ->
            m + rows.filter { it.key == me.key && it.kind == me.kind && it.index != index }
                .associate { r -> r.index to (m[r.index] ?: RowEdit()).copy(category = me.category, categoryByHand = true) }
        }
    }

    /** Apply a change to this row, and to the untouched rows of the same merchant. */
    private fun spread(index: Int, change: (RowEdit, Boolean) -> RowEdit) {
        val rows = state.value?.rows ?: return
        val key = rows.firstOrNull { it.index == index }?.key ?: return
        edits.update { m ->
            val out = m.toMutableMap()
            rows.filter { it.index == index || (it.key == key && it.kind == rows.first { r -> r.index == index }.kind) }.forEach { r ->
                out[r.index] = change(out[r.index] ?: RowEdit(), r.index == index)
            }
            out
        }
    }

    override fun setCard(card: String) { this.card.value = card.trim() }

    // a comment or the people are about this one payment: they don't spread to the same merchant
    override fun setComment(index: Int, comment: String) = edits.update { it + (index to (it[index] ?: RowEdit()).copy(comment = comment)) }
    override fun setPeople(index: Int, people: List<String>) = edits.update { it + (index to (it[index] ?: RowEdit()).copy(people = people)) }

    override fun addAll(onDone: (Undoable) -> Unit) {
        val s = state.value ?: return
        if (s.busy || s.needsCard) return
        busy.value = true
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val entries = all.first()
            val created = mutableListOf<String>()
            val before = mutableListOf<Entry>()
            for (r in s.rows.filter { it.include }) {
                if (r.status == RowStatus.MONEY_BACK) {
                    val spend = entries.firstOrNull { it.id == r.matchId } ?: continue
                    before += spend
                    repository.save(r.applyTo(spend, s.card, now))
                } else r.toEntry(s.card, newEntryId(now), now)?.let { repository.save(it); created += it.id }
            }
            busy.value = false
            PendingImport.clear()
            val what = buildString {
                append("Added ${created.size} entr${if (created.size == 1) "y" else "ies"}")
                if (before.isNotEmpty()) append(" and ${before.size} money back")
            }
            onDone(Undoable(what) {
                viewModelScope.launch {
                    created.forEach { repository.delete(it) }
                    before.forEach { repository.save(it.copy(updatedAt = System.currentTimeMillis())) }
                }
            })
        }
    }

    override fun cancel() = PendingImport.clear()
}
