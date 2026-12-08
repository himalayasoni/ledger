package com.himalayasoni.ledger.core.statement

import com.himalayasoni.ledger.core.domain.withMoneyBack
import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.EntryType
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** What a statement row is. */
enum class RowKind {
    SPEND,       // a purchase
    FEE,         // annual fee, GST, interest, late fee: still money spent, category Fees/Bills
    PAYMENT,     // "PAYMENT RECEIVED": your card bill, paid
    CASHBACK,    // money in
    REFUND,      // a purchase reversed or refunded
    FEE_CREDIT,  // a fee or its tax given back: usually not worth logging
    INCOMING,    // a payment app's "+ ₹": money someone sent you
}

/** What Ledger thinks you should do with it. */
enum class RowStatus {
    NEW,        // not in Ledger yet: add it
    LOGGED,     // you logged it yourself already (same amount, date within 2 days)
    IMPORTED,   // added from a statement before
    CANCELLED,  // a refund and its purchase are both on this statement: they cancel out
    MONEY_BACK, // a refund for a spend you logged: becomes that spend's money back
    NO_MATCH,   // a refund we couldn't place, or a fee credit
}

/** Where a row's category came from, so the review screen can show which ones to check. */
enum class CategorySource { YOU, GUESS, NONE }

data class ImportRow(
    val index: Int,
    val row: StatementRow,
    val kind: RowKind,
    val name: String,
    val category: String,
    val categorySource: CategorySource,
    val status: RowStatus,
    val include: Boolean,
    val matchId: String? = null,     // LOGGED / IMPORTED / MONEY_BACK: the entry in Ledger
    val matchText: String? = null,   // "Zepto ₹363 · 7 Oct"
    val pairIndex: Int? = null,      // CANCELLED: the other row
    val note: String = "",           // the comment the entry gets: where it came from, as printed
    val upi: Boolean = false,        // from a payment app's history (UPI), not a card statement
    val comment: String = "",        // yours, typed on the review page
    val withPeople: List<String> = emptyList(), // a spend shared with these people (you're in it too)
    val suggestions: List<String> = emptyList(), // a merchant you file under several categories: the ones you've used, most first
) {
    val key: String get() = Merchants.key(Merchants.clean(row.raw))
}

/**
 * Decides, row by row, what a statement should add to Ledger. The point is to check the statement against what
 * you already logged, so nothing counts twice:
 * - A spend that matches one of your entries (same amount, within 2 days; the same card or a card spend preferred)
 *   is **already logged** and left out. One you imported from a statement before is **imported**.
 * - "PAYMENT RECEIVED" is your **card bill**, unless you logged that bill already.
 * - A refund whose purchase is on the same statement **cancels out** with it (both left out). A refund for a spend
 *   you logged becomes that spend's **money back**. Anything else is left for you to decide.
 * - Categories come from what you taught Ledger first, then the starter merchant list, and only if that category
 *   is one of yours.
 * Test cases: ImportPlanTest.
 */
fun planImport(
    scan: StatementScan,
    entries: List<Entry>,
    card: String,
    categories: List<String>,
    memory: MerchantMemory = MerchantMemory.from(entries),
): List<ImportRow> {
    val live = entries.filter { !it.deleted }
    val upi = scan.source == ScanSource.UPI
    val app = if (upi) scan.app ?: "payment app" else null
    val used = mutableSetOf<String>()
    fun yours(cat: String) = categories.firstOrNull { it.equals(cat, true) }
    fun days(a: LocalDate, b: LocalDate) = abs(ChronoUnit.DAYS.between(a, b))
    val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
    fun label(e: Entry) = "${e.description.ifBlank { e.category.ifBlank { e.type.label } }} ₹${plain(e.amount)} · ${e.date.format(fmt)}"

    // first pass: kind, name, category
    val base = scan.rows.mapIndexed { i, r ->
        val kind = if (upi) (if (r.credit) RowKind.INCOMING else RowKind.SPEND) else kindOf(r)
        val learned = if (kind == RowKind.SPEND || kind == RowKind.FEE) memory.lookup(r.raw) else null
        val known = Merchants.known(r.raw)
        val name = learned?.name ?: if (upi) Merchants.upiName(r.raw) else when (kind) {
            RowKind.PAYMENT -> "Card bill paid"
            RowKind.CASHBACK -> "Card cashback"
            RowKind.FEE_CREDIT -> "Card fee credit"
            else -> Merchants.clean(r.raw)
        }
        val (cat, src) = when {
            kind != RowKind.SPEND && kind != RowKind.FEE -> "" to CategorySource.NONE
            // one merchant, several purposes (Zepto): no guess; the review page offers the ones you've used
            learned != null && learned.mixed -> "" to CategorySource.NONE
            learned != null && yours(learned.category) != null -> yours(learned.category)!! to CategorySource.YOU
            kind == RowKind.FEE -> (yours("Fees") ?: yours("Bills") ?: yours("Other") ?: "") to CategorySource.GUESS
            // the payment app's own tag ("Fuel", "Food"), turned into one of your categories
            r.tag.isNotBlank() && tagCategory(r.tag, ::yours) != null -> tagCategory(r.tag, ::yours)!! to CategorySource.GUESS
            known != null && yours(known.category) != null -> yours(known.category)!! to CategorySource.GUESS
            else -> "" to CategorySource.NONE
        }
        ImportRow(i, r, kind, name, cat, if (cat.isBlank()) CategorySource.NONE else src, RowStatus.NEW, true,
            note = MerchantMemory.noteFor(r.raw, app) + if (r.emi) " · Pay in EMIs" else "", upi = upi,
            suggestions = learned?.takeIf { it.mixed }?.categories?.mapNotNull { yours(it) }.orEmpty())
    }.toMutableList()

    // refunds that cancel a purchase on this same statement
    for (i in base.indices) {
        val r = base[i]
        if (upi || r.kind != RowKind.REFUND || r.status != RowStatus.NEW) continue
        val j = base.indices.firstOrNull { j ->
            val d = base[j]
            d.kind == RowKind.SPEND && d.status == RowStatus.NEW && abs(d.row.amount - r.row.amount) < 0.01 &&
                d.key == r.key && !d.row.date.isAfter(r.row.date)
        } ?: continue
        base[i] = r.copy(status = RowStatus.CANCELLED, include = false, pairIndex = j, matchText = "cancels the ₹${plain(base[j].row.amount)} on ${base[j].row.date.format(fmt)}")
        base[j] = base[j].copy(status = RowStatus.CANCELLED, include = false, pairIndex = i, matchText = "refunded on ${r.row.date.format(fmt)}")
    }

    return base.map { r ->
        if (r.status != RowStatus.NEW) return@map r
        val note = MerchantMemory.noteFor(r.row.raw, app)
        val window = if (upi) 1 else 2 // a payment app shows the exact day; a card can post a day or two late
        when (r.kind) {
            RowKind.SPEND, RowKind.FEE -> {
                // imported before: the exact printed text, date and amount
                live.firstOrNull { it.id !in used && it.date == r.row.date && abs(it.amount - r.row.amount) < 0.01 && it.note.contains(note) }
                    ?.let { used += it.id; return@map r.copy(status = RowStatus.IMPORTED, include = false, matchId = it.id, matchText = label(it)) }
                live.filter {
                    it.id !in used && it.type == EntryType.SPENT && abs(it.amount - r.row.amount) < 0.51 && days(it.date, r.row.date) <= window
                }.sortedWith(
                    compareByDescending<Entry> { !upi && it.card.equals(card, true) && card.isNotBlank() }
                        .thenByDescending { it.mode.equals(if (upi) "UPI" else "Card", true) }
                        .thenByDescending { Merchants.key(it.description) == r.key }
                        .thenBy { days(it.date, r.row.date) },
                ).firstOrNull()
                    ?.let { used += it.id; r.copy(status = RowStatus.LOGGED, include = false, matchId = it.id, matchText = label(it)) }
                    ?: r
            }
            RowKind.PAYMENT -> live.firstOrNull {
                it.id !in used && it.type == EntryType.CARD_BILL && abs(it.amount - r.row.amount) < 1 && days(it.date, r.row.date) <= 3
            }?.let { used += it.id; r.copy(status = RowStatus.LOGGED, include = false, matchId = it.id, matchText = label(it)) } ?: r
            RowKind.CASHBACK -> live.firstOrNull {
                it.id !in used && it.type == EntryType.RECEIVED && abs(it.amount - r.row.amount) < 0.01 && days(it.date, r.row.date) <= 3
            }?.let { used += it.id; r.copy(status = RowStatus.LOGGED, include = false, matchId = it.id, matchText = label(it)) } ?: r
            RowKind.REFUND -> live.filter {
                it.id !in used && it.type == EntryType.SPENT && it.refund == null && it.amount + 0.01 >= r.row.amount &&
                    !it.date.isAfter(r.row.date) && days(it.date, r.row.date) <= 60 &&
                    (Merchants.key(it.description) == r.key || Merchants.key(Merchants.clean(it.description)) == r.key)
            }.sortedWith(compareBy<Entry> { abs(it.amount - r.row.amount) }.thenBy { days(it.date, r.row.date) }).firstOrNull()
                ?.let { used += it.id; r.copy(status = RowStatus.MONEY_BACK, include = true, matchId = it.id, matchText = label(it)) }
                ?: r.copy(status = RowStatus.NO_MATCH, include = false)
            RowKind.FEE_CREDIT -> r.copy(status = RowStatus.NO_MATCH, include = false)
            RowKind.INCOMING -> {
                live.firstOrNull { it.id !in used && it.date == r.row.date && abs(it.amount - r.row.amount) < 0.01 && it.note.contains(note) }
                    ?.let { used += it.id; return@map r.copy(status = RowStatus.IMPORTED, include = false, matchId = it.id, matchText = label(it)) }
                live.firstOrNull {
                    it.id !in used && it.type != EntryType.SPENT && it.type != EntryType.CARD_BILL &&
                        abs(it.amount - r.row.amount) < 0.01 && days(it.date, r.row.date) <= 1
                }?.let { used += it.id; r.copy(status = RowStatus.LOGGED, include = false, matchId = it.id, matchText = label(it)) } ?: r
            }
        }
    }
}

private val paymentWords = Regex("""payment\s+(received|thank|recd)|thank\s*you|autopay|auto\s*debit|bill\s*pay|\bneft\b|\bimps\b|\bbbps\b""", RegexOption.IGNORE_CASE)
private val cashbackWords = Regex("""cash\s*back|reward.*credit""", RegexOption.IGNORE_CASE)
private val feeCreditWords = Regex("""revers|waiver|\bigst\s*cr|\bgst\s*cr|\bcgst\s*cr|\bsgst\s*cr|fee.*credit""", RegexOption.IGNORE_CASE)
private val feeWords = Regex("""annual\s*fee|joining\s*fee|renewal\s*fee|late\s*(payment\s*)?fee|finance\s*charge|interest|\bigst\b|\bcgst\b|\bsgst\b|\bgst\b|surcharge|over\s*limit|processing\s*fee|emi\s*(principal|interest)""", RegexOption.IGNORE_CASE)

fun kindOf(r: StatementRow): RowKind = when {
    r.credit && paymentWords.containsMatchIn(r.raw) -> RowKind.PAYMENT
    r.credit && cashbackWords.containsMatchIn(r.raw) -> RowKind.CASHBACK
    r.credit && feeCreditWords.containsMatchIn(r.raw) -> RowKind.FEE_CREDIT
    r.credit -> RowKind.REFUND
    feeWords.containsMatchIn(r.raw) -> RowKind.FEE
    else -> RowKind.SPEND
}

/** "PYU*ZEPTO…" → the entry it becomes (card spends are Card / this card), or null for rows that change an existing one. */
fun ImportRow.toEntry(card: String, id: String, now: Long): Entry? {
    // your comment first; where it came from after it (that part is what teaches Ledger the merchant)
    val text = if (comment.isBlank()) note else comment.trim() + " · " + note
    val shared = if (kind == RowKind.SPEND || kind == RowKind.FEE) withPeople.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() } else emptyList()
    val base = Entry(
        id = id, type = EntryType.SPENT, amount = row.amount, date = row.date, description = name, note = text,
        withPeople = shared, includesMe = true, createdAt = now, updatedAt = now,
    )
    if (upi) return if (kind == RowKind.INCOMING) base.copy(type = EntryType.RECEIVED, mode = "UPI")
    else base.copy(category = category.ifBlank { "Other" }, mode = "UPI")
    return when (kind) {
        RowKind.SPEND, RowKind.FEE -> base.copy(category = category.ifBlank { "Other" }, mode = "Card", card = card)
        RowKind.PAYMENT -> base.copy(type = EntryType.CARD_BILL, mode = "UPI", card = card)
        RowKind.CASHBACK, RowKind.FEE_CREDIT, RowKind.REFUND, RowKind.INCOMING ->
            if (status == RowStatus.MONEY_BACK) null else base.copy(type = EntryType.RECEIVED, mode = "Card", card = card)
    }
}

/** For a MONEY_BACK row: the matched spend with this refund recorded as money back, arrived on the card. */
fun ImportRow.applyTo(spend: Entry, card: String, now: Long): Entry =
    spend.withMoneyBack(row.amount, from = "", arrived = true, confirmed = row.date, received = row.date, to = "Card", card = card, now = now)

/** A payment app's tag as one of your categories: the same name, or the usual one for it ("Fuel" → Transport). */
private fun tagCategory(tag: String, yours: (String) -> String?): String? {
    yours(tag)?.let { return it }
    val t = tag.lowercase()
    val guess = when {
        "fuel" in t || "travel & transport" in t || "cab" in t || "metro" in t -> "Transport"
        "food" in t || "dining" in t || "restaurant" in t -> "Food"
        "grocer" in t -> "Groceries"
        "shop" in t -> "Shopping"
        "bill" in t || "recharge" in t || "utilit" in t || "electric" in t -> "Bills"
        "travel" in t || "flight" in t || "train" in t || "hotel" in t -> "Travel"
        "entertain" in t || "movie" in t -> "Fun"
        "medic" in t || "health" in t || "pharma" in t -> "Health"
        "rent" in t -> "Rent"
        else -> return null // "Money Transfer": a person; nothing to guess
    }
    return yours(guess)
}

private fun plain(v: Double): String = if (v % 1.0 == 0.0) "%,d".format(v.toLong()) else "%,.2f".format(v)
