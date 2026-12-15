package com.himalayasoni.ledger.core.order

import com.himalayasoni.ledger.core.domain.mainCategory
import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.Item
import com.himalayasoni.ledger.core.model.Order
import com.himalayasoni.ledger.core.model.Part
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * An order's items on the payment they belong to.
 *
 * An item's category is "" when it counts in the payment's own category, and set when it differs. When the items
 * fall in two or more categories, the payment is split into parts by category (see Parts.kt): each part is its
 * items' share of what was paid, so the fees and discounts are shared out the same way. A ₹655 Blinkit order of
 * ₹603 cigarettes and ₹52 chips, paid ₹685 with fees, counts Cigarettes ₹630.62 and Munchies ₹54.38.
 */

/** The category an item counts in. */
fun Item.categoryIn(e: Entry): String = category.ifBlank { e.category }

/**
 * The payment with these items on it. Item categories decide the payment's category, or its parts when they
 * differ. A payment already split by hand keeps its parts when no item says otherwise.
 */
fun Entry.withOrder(order: Order, now: Long): Entry {
    val anySet = order.items.any { it.category.isNotBlank() }
    if (!anySet) return copy(order = order, updatedAt = now)
    val cats = order.items.map { it.category.ifBlank { category } }.distinctBy { it.lowercase() }
    if (cats.size == 1) {
        // one category for everything: it's the payment's, and the items needn't repeat it
        return copy(order = order.copy(items = order.items.map { it.copy(category = "") }), category = cats[0], parts = emptyList(), updatedAt = now)
    }
    val parts = orderParts(order, amount, category)
    return copy(order = order, parts = parts, category = mainCategory(parts), updatedAt = now)
}

/** One item's category changed (on the payment's page). */
fun Entry.withItemCategory(index: Int, cat: String, now: Long): Entry {
    val o = order ?: return this
    if (index !in o.items.indices) return this
    // fix each item's category first, so changing the payment's own category doesn't move the others
    val items = o.items.mapIndexed { i, it -> if (i == index) it.copy(category = cat) else it.copy(category = it.categoryIn(this)) }
    return withOrder(o.copy(items = items), now)
}

/**
 * Parts by category, each its items' share of [amount] (what was paid, fees and discounts included), to the paisa.
 * Rounding is settled on the biggest part, so the parts add up to [amount] exactly.
 */
fun orderParts(order: Order, amount: Double, fallback: String): List<Part> {
    val byCat = order.items.groupBy { it.category.ifBlank { fallback } }.mapValues { (_, its) -> its.sumOf { it.amount } }
    val itemsSum = byCat.values.sum()
    if (byCat.size < 2 || itemsSum <= 0) return emptyList()
    val raw = byCat.map { (cat, v) -> Part(Math.round(amount * v / itemsSum * 100) / 100.0, cat) }
    val diff = Math.round((amount - raw.sumOf { it.amount }) * 100) / 100.0
    val big = raw.indices.maxBy { raw[it].amount }
    return raw.mapIndexed { i, p -> if (i == big) p.copy(amount = Math.round((p.amount + diff) * 100) / 100.0) else p }
}

/**
 * Payments already in the ledger this order could be: money out, within ₹1 of the order's total, on the order's
 * date (a day before to three after, as card statements post late) or, with no date on the page, in the last
 * 60 days. Payments with another order's items aren't offered; the same order's are, first.
 * Closest date first.
 */
fun List<Entry>.paymentsFor(read: ReadOrder, today: LocalDate): List<Entry> {
    val near = read.date ?: today
    return filter { e ->
        !e.deleted && e.type.chargeable && abs(e.amount - read.total) <= ReadOrder.TOLERANCE &&
            (e.order == null || (read.id.isNotEmpty() && e.order.id == read.id)) &&
            if (read.date != null) !e.date.isBefore(read.date.minusDays(1)) && !e.date.isAfter(read.date.plusDays(3))
            else !e.date.isBefore(today.minusDays(60)) && !e.date.isAfter(today)
    }.sortedWith(compareBy<Entry> { if (read.id.isNotEmpty() && it.order?.id == read.id) 0 else 1 }
        .thenBy { abs(ChronoUnit.DAYS.between(it.date, near)) }
        .thenByDescending { it.createdAt })
}

/** The payment this order was already added to, if it was. */
fun List<Entry>.withOrderId(id: String): Entry? =
    if (id.isEmpty()) null else firstOrNull { !it.deleted && it.order?.id == id }

/**
 * What each thing you've bought counts as, learned from your orders. Items are known by name; a new item from a
 * brand you've only ever put in one category is a guess at that category ("Bingo! Mad Angles" after two other
 * Bingo! packs went in Munchies).
 */
class ItemMemory(entries: List<Entry>) {
    data class Guess(val category: String, val sure: Boolean)

    private val byName = mutableMapOf<String, MutableList<String>>()
    private val byBrand = mutableMapOf<String, MutableSet<String>>()

    init {
        entries.filter { !it.deleted && it.order != null }.sortedByDescending { it.updatedAt }.forEach { e ->
            e.order!!.items.forEach { item ->
                val cat = item.categoryIn(e).ifBlank { return@forEach }
                byName.getOrPut(OrderReader.key(item.name)) { mutableListOf() } += cat
                brand(item.name)?.let { byBrand.getOrPut(it) { mutableSetOf() } += cat }
            }
        }
    }

    /** The category this item went in most (ties: most recently), or the brand's one category as a guess. */
    fun lookup(name: String): Guess? {
        byName[OrderReader.key(name)]?.let { cats ->   // newest first
            val counts = cats.groupingBy { it }.eachCount()
            return Guess(counts.keys.maxWith(compareBy<String> { counts.getValue(it) }.thenByDescending { cats.indexOf(it) }), true)
        }
        val b = brand(name) ?: return null
        return byBrand[b]?.distinctBy { it.lowercase() }?.singleOrNull()?.let { Guess(it, false) }
    }

    /** The first word, when it's a real word (a brand: "Kurkure", "Bingo!", "Amul"). */
    private fun brand(name: String): String? = OrderReader.key(name).substringBefore(' ').takeIf { it.length >= 3 && it.any(Char::isLetter) }
}
