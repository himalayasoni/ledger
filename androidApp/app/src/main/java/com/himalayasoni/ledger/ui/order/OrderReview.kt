package com.himalayasoni.ledger.ui.order

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.himalayasoni.ledger.core.data.EntryRepository
import com.himalayasoni.ledger.core.data.SettingsRepository
import com.himalayasoni.ledger.core.domain.allCategories
import com.himalayasoni.ledger.core.domain.newEntryId
import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.EntryType
import com.himalayasoni.ledger.core.money.formatRupees
import com.himalayasoni.ledger.core.order.ItemMemory
import com.himalayasoni.ledger.core.order.ReadOrder
import com.himalayasoni.ledger.core.order.orderParts
import com.himalayasoni.ledger.core.order.paymentsFor
import com.himalayasoni.ledger.core.order.withOrder
import com.himalayasoni.ledger.core.order.withOrderId
import com.himalayasoni.ledger.ui.people.Undoable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Orders read off screenshots, waiting for you to review them, one at a time. Set by the quick add pop-up;
 * the app shows the order page while there are some. Memory only: nothing is kept until you save.
 */
object PendingOrders {
    private val _orders = MutableStateFlow<List<ReadOrder>>(emptyList())
    val orders: StateFlow<List<ReadOrder>> = _orders.asStateFlow()
    private val _done = MutableStateFlow(0)
    /** How many of this batch were reviewed already ("2 of 3"). */
    val done: StateFlow<Int> = _done.asStateFlow()
    fun start(orders: List<ReadOrder>) { _done.value = 0; _orders.value = orders }
    fun next() { _orders.update { it.drop(1) }; _done.update { it + 1 } }
    fun clear() { _orders.value = emptyList(); _done.value = 0 }
}

/** One item on the page. [guessed]: its category was guessed from its brand. [unsure]: its price may be misread. */
data class OrderItemUi(
    val index: Int, val name: String, val detail: String, val amount: String, val value: Double, val mrp: String?,
    val category: String, val guessed: Boolean, val unsure: Boolean, val cut: Boolean,
)

/** A payment this order could go on; [id] null is a new payment. */
data class PaymentChoice(val id: String?, val title: String, val detail: String)

data class OrderUiState(
    val title: String,                  // "Blinkit order"
    val subtitle: String,               // "5 items · ₹685 · 21 Nov"
    val position: String?,              // "1 of 2"
    val checkOk: Boolean,
    val check: String,                  // "Adds up to the bill" / what doesn't
    val items: List<OrderItemUi>,
    val charges: List<Pair<String, String>>,   // "Handling fee" to "₹13"
    val total: String,
    val choices: List<PaymentChoice>,
    val chosen: String?,                // a choice's id, null = new payment
    val already: Boolean,               // the chosen payment has this order already: saving updates it
    val name: String,                   // a new payment's name
    val category: String,               // the order's own category (items without one of their own)
    val categories: List<String>,
    val split: String?,                 // "Counts as Cigarettes ₹630.62 · Munchies ₹54.38"
    val open: Int? = null,              // the item whose categories are showing
    val busy: Boolean = false,
    val hidden: Set<String> = emptySet(),
) {
    fun shows(cat: String) = if (cat.lowercase() in hidden) "Private" else cat
    val needsCategory: Boolean get() = items.any { it.category.isBlank() }
}

interface OrderActions {
    fun choose(id: String?) {}
    fun rename(name: String) {}
    /** The whole order's category: every item without its own. */
    fun setCategory(cat: String) {}
    fun setItemCategory(index: Int, cat: String) {}
    /** A price read wrong, typed right. */
    fun setItemAmount(index: Int, amount: Double) {}
    fun open(index: Int?) {}
    fun save(onDone: (Undoable) -> Unit) {}
    /** Not this one: on to the next order, if any. */
    fun skip() {}
    fun cancel() {}
}

private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/**
 * The page, from the order and your ledger. Pure, so it's tested without a phone.
 * Each item's category: the one you picked, else what it went in before (ItemMemory), else the order's.
 * The order's category: the one you picked, else the chosen payment's, else the most common of the items'.
 */
internal fun buildOrderState(
    asRead: ReadOrder, entries: List<Entry>, cats: List<String>, hidden: Set<String>,
    today: LocalDate, position: String?, edits: OrderEditsView, busy: Boolean,
): OrderUiState {
    val read = asRead.withAmounts(edits.amounts)
    val already = entries.withOrderId(read.id)
    val payments = entries.paymentsFor(read, today)
    val defaultChoice = already?.id ?: payments.firstOrNull()?.id
    val chosenId = if (edits.chosenSet) edits.chosen else defaultChoice
    val chosen = entries.firstOrNull { it.id == chosenId }
    val memory = ItemMemory(entries)
    val guesses = read.items.map { memory.lookup(it.name) }
    val fromItems = guesses.mapNotNull { it?.category }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    val orderCat = edits.category ?: chosen?.category?.takeIf { it.isNotBlank() && chosen.parts.isEmpty() } ?: fromItems.orEmpty()
    val itemCats = read.items.indices.map { i -> edits.items[i] ?: guesses[i]?.category ?: orderCat }
    val app = read.app.ifBlank { chosen?.description.orEmpty() }
    val date = chosen?.date ?: read.date ?: today

    val total = chosen?.amount ?: read.total
    val split = run {
        val order = read.toOrder().copy(items = read.items.mapIndexed { i, it -> it.copy(category = itemCats[i]) })
        orderParts(order, total, orderCat).takeIf { it.isNotEmpty() && itemCats.none { it.isBlank() } }
            ?.joinToString(" · ", prefix = "Counts as ") { "${if (it.category.lowercase() in hidden) "Private" else it.category} ${formatRupees(it.amount)}" }
    }
    val choices = payments.map { e ->
        PaymentChoice(e.id, e.description.ifBlank { e.category.ifBlank { "Payment" } },
            listOf(e.date.format(DAY), formatRupees(e.amount), if (e.mode.equals("Card", true) && e.card.isNotBlank()) "${e.card} card" else e.mode)
                .filter { it.isNotBlank() }.joinToString(" · "))
    } + PaymentChoice(null, "A new payment", "${formatRupees(read.total)} · ${date.format(DAY)}")

    val check = when {
        read.addsUp -> "Adds up to the bill"
        read.itemsAddUp == false -> "The items come to ${formatRupees(read.itemsSum)}, the bill says ${formatRupees(read.itemTotal!!)}. Check the prices, or share the rest of the order."
        read.billAddsUp == false -> "Items and fees come to ${formatRupees((read.itemTotal ?: read.itemsSum) + read.chargesSum)}, the bill says ${formatRupees(read.paid!!)}. A fee may be missing."
        else -> "No total on the screenshot: scroll down to the bill and share that too, to check it."
    }
    return OrderUiState(
        title = if (app.isBlank()) "Order" else "$app order",
        subtitle = listOf("${read.items.size} item${if (read.items.size == 1) "" else "s"}", formatRupees(read.total), date.format(DAY)).joinToString(" · "),
        position = position,
        checkOk = read.addsUp,
        check = check,
        items = read.items.mapIndexed { i, it ->
            OrderItemUi(
                i, it.name,
                listOfNotNull(it.size.ifBlank { null }, if (it.qty > 1) "${it.qty} units" else null).joinToString(" · "),
                formatRupees(it.amount), it.amount, it.mrp.takeIf { m -> m > it.amount }?.let(::formatRupees),
                itemCats[i], guessed = edits.items[i] == null && guesses[i]?.sure == false, unsure = i in read.unsure, cut = it.cut,
            )
        },
        charges = read.charges.map { it.label to (if (it.amount < 0) "−" else "") + formatRupees(kotlin.math.abs(it.amount)) },
        total = formatRupees(read.total),
        choices = choices,
        chosen = chosenId,
        already = already != null && already.id == chosenId,
        name = edits.name ?: app,
        category = orderCat,
        categories = cats.filter { it.lowercase() !in hidden },
        split = split,
        open = edits.open,
        busy = busy,
        hidden = hidden,
    )
}

/** Your changes on the page: the payment picked, a new payment's name, the order's category, items' categories, the item open. */
internal data class OrderEditsView(
    val chosen: String? = null, val chosenSet: Boolean = false, val name: String? = null,
    val category: String? = null, val items: Map<Int, String> = emptyMap(), val open: Int? = null,
    val amounts: Map<Int, Double> = emptyMap(),
)

/** The order with the prices you corrected: those items are no longer unsure, and the bill is checked again. */
internal fun ReadOrder.withAmounts(amounts: Map<Int, Double>): ReadOrder =
    if (amounts.isEmpty()) this else copy(
        items = items.mapIndexed { i, it -> amounts[i]?.let { a -> it.copy(amount = a) } ?: it },
        unsure = unsure - amounts.keys,
    )

/**
 * Saves the order onto the payment you chose (or a new one). Items in the order's category store none of their
 * own; the rest keep theirs, and the payment splits into parts by category (core's withOrder).
 */
class OrderViewModel(
    private val repository: EntryRepository,
    settings: SettingsRepository,
) : ViewModel(), OrderActions {
    private val edits = MutableStateFlow(OrderEditsView())
    private val busy = MutableStateFlow(false)
    private val all = repository.observeEntries()
    private val privacy = combine(settings.privateCategories, settings.showPrivate) { p, show -> if (show) emptySet() else p.map { it.lowercase() }.toSet() }
    private val cats = combine(all, settings.customCategories, settings.removedCategories) { e, custom, removed -> e.allCategories(custom, removed, emptySet()) }

    val state: StateFlow<OrderUiState?> = run {
        val out = MutableStateFlow<OrderUiState?>(null)
        viewModelScope.launch {
            combine(PendingOrders.orders, PendingOrders.done, all, cats, privacy) { orders, done, entries, c, hidden -> Inputs(orders, done, entries, c, hidden) }
                .combine(edits) { i, e -> i to e }
                .combine(busy) { (i, e), b ->
                    val read = i.orders.firstOrNull() ?: return@combine null
                    val count = i.orders.size + i.done
                    buildOrderState(read, i.entries, i.cats, i.hidden, LocalDate.now(), if (count > 1) "${i.done + 1} of $count" else null, e, b)
                }.collect { out.value = it }
        }
        // each order starts with no edits
        viewModelScope.launch { var last: ReadOrder? = null; PendingOrders.orders.collect { o -> if (o.firstOrNull() !== last) { last = o.firstOrNull(); edits.value = OrderEditsView() } } }
        out.asStateFlow()
    }

    private data class Inputs(val orders: List<ReadOrder>, val done: Int, val entries: List<Entry>, val cats: List<String>, val hidden: Set<String>)

    override fun choose(id: String?) = edits.update { it.copy(chosen = id, chosenSet = true) }
    override fun rename(name: String) = edits.update { it.copy(name = name) }
    override fun setCategory(cat: String) = edits.update { it.copy(category = cat) }
    override fun setItemCategory(index: Int, cat: String) = edits.update { it.copy(items = it.items + (index to cat), open = null) }
    override fun open(index: Int?) = edits.update { it.copy(open = if (it.open == index) null else index) }
    override fun setItemAmount(index: Int, amount: Double) = edits.update { it.copy(amounts = it.amounts + (index to amount)) }
    override fun skip() = PendingOrders.next()
    override fun cancel() = PendingOrders.clear()

    override fun save(onDone: (Undoable) -> Unit) {
        val s = state.value ?: return
        val read = PendingOrders.orders.value.firstOrNull()?.withAmounts(edits.value.amounts) ?: return
        if (s.busy || s.needsCategory) return
        busy.value = true
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val entries = all.first()
            val before = entries.firstOrNull { it.id == s.chosen }
            val base = before ?: Entry(
                id = newEntryId(now), type = EntryType.SPENT, amount = read.total, date = read.date ?: LocalDate.now(),
                description = s.name.trim().ifBlank { read.app.ifBlank { "Order" } },
                mode = read.paidWith.ifBlank { "UPI" }, createdAt = now, updatedAt = now,
            )
            val main = s.category
            val items = read.items.mapIndexed { i, it -> it.copy(category = s.items[i].category.takeIf { c -> !c.equals(main, true) }.orEmpty()) }
            val saved = base.copy(category = main.ifBlank { base.category }, description = if (before == null) base.description else base.description.ifBlank { s.name })
                .withOrder(read.toOrder().copy(items = items, app = read.app.ifBlank { s.name.trim() }), now)
            repository.save(saved)
            busy.value = false
            PendingOrders.next()
            val msg = if (before == null) "Added ${saved.description} with ${items.size} items" else "Added ${items.size} items to ${saved.description.ifBlank { "the payment" }}"
            onDone(Undoable(msg) {
                viewModelScope.launch {
                    if (before == null) repository.delete(saved.id) else repository.save(before.copy(updatedAt = System.currentTimeMillis()))
                }
            })
        }
    }
}
