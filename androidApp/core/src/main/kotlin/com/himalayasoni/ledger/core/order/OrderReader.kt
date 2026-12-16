package com.himalayasoni.ledger.core.order

import com.himalayasoni.ledger.core.model.Charge
import com.himalayasoni.ledger.core.model.Item
import com.himalayasoni.ledger.core.model.Order
import com.himalayasoni.ledger.core.scan.OcrLine
import com.himalayasoni.ledger.core.scan.PaymentScreen
import com.himalayasoni.ledger.core.statement.StatementReader
import java.time.LocalDate
import kotlin.math.abs

/**
 * What an order page says: the items, the bill's other lines, and what was paid.
 * @property itemTotal the bill's own "Item total" line, when it prints one
 * @property paid the bill's final total ("Total Bill", "You pay", "Paid")
 * @property paidWith "Card", "UPI" or "Cash" when the page says how it was paid, else ""
 * @property unsure items whose amount was a best guess (a ₹ that may have been read as a 7)
 * @property counted the page says how many items it has ("7 items in order"), a sign it's an order page
 */
data class ReadOrder(
    val app: String = "",
    val id: String = "",
    val date: LocalDate? = null,
    val items: List<Item> = emptyList(),
    val itemTotal: Double? = null,
    val charges: List<Charge> = emptyList(),
    val paid: Double? = null,
    val paidWith: String = "",
    val unsure: Set<Int> = emptySet(),
    val counted: Boolean = false,
    /** Second readings of uncertain numbers, tried when the bill doesn't add up (see OrderReader.settle). */
    val others: Others = Others(),
) {
    val itemsSum: Double get() = items.sumOf { it.amount }
    val chargesSum: Double get() = charges.sumOf { it.amount }

    /** The items add up to the bill's item total; null when the bill doesn't print one. */
    val itemsAddUp: Boolean? get() = itemTotal?.let { abs(it - itemsSum) < TOLERANCE }

    /** Item total plus fees, less discounts, comes to what was paid; null when no total was read. */
    val billAddsUp: Boolean? get() = paid?.let { abs((itemTotal ?: itemsSum) + chargesSum - it) < TOLERANCE }

    /** Everything checks out: no line is missing or misread. */
    val addsUp: Boolean get() = items.isNotEmpty() && itemsAddUp != false && billAddsUp == true

    /** What the payment was: the bill's total, or the lines added up when no total was read. */
    val total: Double get() = paid ?: ((itemTotal ?: itemsSum) + chargesSum)

    /** Enough to be sure this is an order page and not some other list with prices. */
    val isOrder: Boolean get() = items.isNotEmpty() && (counted || itemsAddUp == true || billAddsUp == true)

    fun toOrder(): Order = Order(app, id, items, charges)

    /** By position: items, charges, then the item total and the paid total. */
    data class Others(
        val items: Map<Int, Double> = emptyMap(),
        val charges: Map<Int, Double> = emptyMap(),
        val itemTotal: Double? = null,
        val paid: Double? = null,
    )

    companion object {
        /** Bills round to the rupee (₹292.05 shown as ₹292), so lines that agree within ₹1 agree. */
        const val TOLERANCE = 1.0
    }
}

/**
 * Reads the order page of a shopping or food app (Zepto, Blinkit, Instamart, Amazon, Flipkart Minutes, Swiggy,
 * Zomato and others) from text recognition's lines.
 *
 * There are no per-app layouts here. Order pages share a shape, and the reader follows that shape:
 * - a list of items, each a name (one or more lines), an optional pack line ("500 g • 2 units", "53 g x 1")
 *   and a price at the right, sometimes beside a struck-out MRP;
 * - then the bill: an item total, fees and discounts, and a final total.
 *
 * Every page checks itself: the items must add up to the item total, and the item total plus fees less discounts
 * to what was paid. A misread price (a ₹ read as a 7) shows up as a bill that doesn't add up, and where exactly
 * one reading of an uncertain number makes it add up, that reading is used and the item is marked unsure.
 */
object OrderReader {

    /** One screenshot's worth: what it shows of the order. */
    fun read(lines: List<OcrLine>, today: LocalDate): ReadOrder = settle(raw(lines, today))

    private fun raw(lines: List<OcrLine>, today: LocalDate): ReadOrder {
        val width = widthOf(lines)
        val rows = rows(lines, width)
        if (rows.isEmpty()) return ReadOrder()
        val all = rows.joinToString("\n") { it.text }
        // "7 items in order" heads the list. An order in shipments has one per shipment too ("4 items in shipment"),
        // so the list starts after the first, and the others are headings within it.
        val countRow = rows.indexOfFirst { countWords.containsMatchIn(it.text) }

        // where the bill starts: the item total (or MRP / listing price above it), else the first fee or total
        val from = countRow + 1
        var billAt = (from until rows.size).firstOrNull { i -> rows[i].label.let { itemTotalWords.containsMatchIn(it) || mrpWords.containsMatchIn(it) } }
        if (billAt == null) billAt = (from until rows.size).firstOrNull { i -> rows[i].hasMoney && (feeWords.containsMatchIn(rows[i].label) || totalWords.containsMatchIn(rows[i].label)) }
        val itemRows = rows.subList(from.coerceAtMost(rows.size), billAt ?: rows.size).filter { !countWords.containsMatchIn(it.text) }
        val billRows = if (billAt == null) emptyList() else rows.subList(billAt, rows.size)

        val items = items(itemRows, width)
        val bill = bill(billRows)
        val read = ReadOrder(
            app = appOf(all),
            id = idOf(rows),
            date = PaymentScreen.date(rows.map { OcrLine(it.text) }, today),
            items = items.map { it.item },
            itemTotal = bill.itemTotal?.value,
            charges = bill.charges.map { it.first },
            paid = bill.paid?.value,
            paidWith = paidWithOf(billRows.joinToString(" ") { it.text }),
            counted = countRow >= 0,
            others = ReadOrder.Others(
                items = items.withIndex().mapNotNull { (i, f) -> f.other?.let { i to it } }.toMap(),
                charges = bill.charges.withIndex().mapNotNull { (i, c) -> c.second?.let { i to it } }.toMap(),
                itemTotal = bill.itemTotal?.other, paid = bill.paid?.other,
            ),
        )
        return read
    }

    /**
     * Several screenshots, in the order they were shared. A screenshot carries on the order before it when that
     * one hasn't reached its total yet (scrolling down a long order), or when it has no items or bill of its own
     * (the order's details below the bill: its number, its date), and it doesn't show a different order number.
     * Items both show (the overlap of a scroll) are counted once.
     */
    fun readAll(images: List<List<OcrLine>>, today: LocalDate, app: String = ""): List<ReadOrder> {
        val out = mutableListOf<ReadOrder>()
        for (img in images) {
            val r = raw(img, today)
            val last = out.lastOrNull()
            val detailsOnly = r.items.isEmpty() && r.paid == null && r.itemTotal == null
            val carriesOn = last != null && (last.paid == null || detailsOnly) && (r.id.isEmpty() || last.id.isEmpty() || r.id == last.id)
            if (carriesOn) out[out.lastIndex] = join(last!!, r) else out += r
        }
        // most order pages don't name their app; the screenshot's file name may (see appOfFile)
        return out.map(::settle).filter { it.isOrder }.map { if (it.app.isEmpty() && app.isNotBlank()) it.copy(app = app) else it }
    }

    private val screenshotName = Regex("""^Screenshot_\d{8}[-_]\d{6}(?:\d*)_(.+?)\.\w+$""", RegexOption.IGNORE_CASE)

    /**
     * The app a screenshot was taken in, from its file name: Samsung phones name screenshots after the app on
     * screen ("Screenshot_20261216_083719_Zepto.jpg"). "" when the name doesn't say (other phones, a renamed file).
     */
    fun appOfFile(name: String): String {
        val label = screenshotName.find(name.trim())?.groupValues?.get(1)?.replace('_', ' ')?.trim().orEmpty()
        if (label.isEmpty()) return ""
        return appOf(label).ifEmpty { label }
    }

    private fun join(a: ReadOrder, b: ReadOrder): ReadOrder {
        // the longest run of a's last items that b starts with is the overlap
        // an item cut off at the edge of one screenshot is whole in the other: same price, and one name starts or
        // ends the other ("Kurkure Namkeen Masala Munch" / "… Multigrain Snacks", "Smokey Lust")
        fun same(x: Item, y: Item) = x.amount == y.amount && key(x.name).let { kx -> key(y.name).let { ky ->
            kx.startsWith(ky) || ky.startsWith(kx) || kx.endsWith(ky) || ky.endsWith(kx) } }
        val overlap = (minOf(a.items.size, b.items.size) downTo 0).first { k ->
            (0 until k).all { same(a.items[a.items.size - k + it], b.items[it]) }
        }
        val both = (0 until overlap).map { k ->
            val x = a.items[a.items.size - overlap + k]; val y = b.items[k]
            y.copy(name = if (y.name.length >= x.name.length) y.name else x.name, cut = if (y.name.length >= x.name.length) y.cut else x.cut,
                size = y.size.ifEmpty { x.size }, mrp = maxOf(x.mrp, y.mrp))
        }
        val items = a.items.dropLast(overlap) + both + b.items.drop(overlap)
        val unsure = a.unsure.filter { it < a.items.size - overlap }.toSet() + b.unsure.map { it + a.items.size - overlap }
        val hasBill = b.paid != null || b.itemTotal != null
        val shift = a.items.size - overlap
        val others = ReadOrder.Others(
            items = a.others.items.filterKeys { it < shift } + b.others.items.mapKeys { it.key + shift },
            charges = if (hasBill) b.others.charges else a.others.charges,
            itemTotal = if (hasBill) b.others.itemTotal else a.others.itemTotal,
            paid = b.others.paid ?: a.others.paid,
        )
        return ReadOrder(
            app = a.app.ifEmpty { b.app }, id = a.id.ifEmpty { b.id }, date = a.date ?: b.date, items = items,
            itemTotal = if (hasBill) b.itemTotal else a.itemTotal,
            charges = if (hasBill) b.charges else a.charges,
            paid = b.paid ?: a.paid, paidWith = b.paidWith.ifEmpty { a.paidWith },
            unsure = unsure, counted = a.counted || b.counted, others = others,
        )
    }

    // ---------- reading the text ----------

    /** A number on the page, possibly with a second reading (a leading 7 or 2 that may be a ₹). */
    private data class Amount(val value: Double, val other: Double? = null)

    /** One row of the page: pieces at the same height, with the amounts taken out of the text into [amounts]. */
    private class Row(val pieces: List<OcrLine>, width: Int) {
        val text = pieces.joinToString(" ") { it.text.trim() }
        val mid = pieces.map { it.top + it.height / 2 }.average()
        val height = pieces.maxOf { it.height }
        val amounts = mutableListOf<Amount>()
        /** Shown as money off: a minus sign, or in brackets. */
        var negative = false
        /** Ends in "FREE" (a waived fee). */
        var free = freeAtEnd.containsMatchIn(text)
        /** How tall the row's words are (not its numbers): a bill line's small print is shorter than its label. */
        var labelHeight = 0
        /** A receipt's Quantity column. */
        var qty: Int? = null
        private val words = mutableListOf<Pair<String, Int>>()
        val label: String
        /** The label without its small print ("Restaurant Packaging Charges", not "… This is decided by the restaurant"). */
        val mainLabel: String get() = words.filter { it.second >= labelHeight * 0.8 }.joinToString(" ") { it.first }.trim()

        init {
            val sb = StringBuilder()
            val withRupee = pieces.any { rupees.containsMatchIn(it.text) }
            for (p in pieces) {
                val t = p.text.trim()
                val b = bare.matchEntire(t)
                if (b != null && !withRupee && p.left > width / 2) {
                    // a number on its own at the right: an amount whose ₹ was lost or misread
                    val digits = b.groupValues[3]
                    val guess = b.groupValues[2].isEmpty() && !p.digitsChecked && digits.length >= 2 && digits[0] in "72" && digits[1].isDigit()
                    amounts += Amount(num(digits), if (guess) num(digits.substring(1)) else null)
                    if (b.groupValues[1].isNotBlank() && b.groupValues[1].trim() != "+") negative = true
                    continue
                }
                val count = if (b != null && withRupee && b.groupValues[1].isEmpty() && b.groupValues[2].isEmpty()) t.toIntOrNull()?.takeIf { it in 1..99 } else null
                if (count != null) { qty = count; continue }
                var rest = t
                for (m in rupees.findAll(t)) {
                    amounts += Amount(num(m.groupValues[3]))
                    if (m.groupValues[1].isNotEmpty() || m.groupValues[2].isNotEmpty()) negative = true
                    rest = rest.replace(m.value, " ")
                }
                if (rest.any { it.isLetter() }) { labelHeight = maxOf(labelHeight, p.height); words += rest.trim() to p.height }
                sb.append(' ').append(rest)
            }
            label = sb.toString().replace(freeAtEnd, "").replace(Regex("""\s+"""), " ").trim().trimEnd('+', '-', '−', '–', ':').trim()
        }
        val hasMoney get() = amounts.isNotEmpty() || free
    }

    private const val NUM = """[0-9][0-9,]*(?:\.[0-9]{1,2})?"""
    private val rupees = Regex("""([-−–]\s*)?(\(\s*)?₹\s*($NUM)\s*\)?""")
    /** A piece that's only a number, maybe with a ₹ text recognition got wrong in front. */
    private val bare = Regex("""^([-−–+]\s*)?([₹ZzR%<])?\s*($NUM)$""")
    private val freeAtEnd = Regex("""\bfree\s*$""", RegexOption.IGNORE_CASE)

    /** The page's rows. [width] is the page's width, to tell what's at the right. */
    private fun rows(lines: List<OcrLine>, width: Int): List<Row> =
        StatementReader.joinPieces(lines).flatMap(::lines).map { Row(it, width) }

    /**
     * Pieces joined as one row because they're at about the same height, but standing one above the other (a name
     * that wraps, read with tall boxes), are two lines: pieces that overlap left to right can't share a line.
     */
    private fun lines(row: List<OcrLine>): List<List<OcrLine>> {
        if (row.size < 2 || row.none { it.width > 0 }) return listOf(row)
        val out = mutableListOf<MutableList<OcrLine>>()
        for (p in row.sortedBy { it.top }) {
            val fits = out.firstOrNull { line -> line.none { q -> overlap(p, q) > 0.5 * minOf(p.width, q.width) } }
            if (fits != null) fits += p else out += mutableListOf(p)
        }
        return out.map { l -> l.sortedBy { it.left } }
    }

    private fun overlap(a: OcrLine, b: OcrLine) = minOf(a.left + a.width, b.left + b.width) - maxOf(a.left, b.left)

    private fun widthOf(lines: List<OcrLine>): Int =
        if (lines.any { it.width > 0 }) lines.maxOf { it.left + it.width } else ((lines.maxOfOrNull { it.left } ?: 0) * 1.15).toInt()

    private fun num(s: String) = s.replace(",", "").toDoubleOrNull() ?: 0.0

    // ---------- the items ----------

    private class Found(val item: Item, val other: Double?)

    private val pack = Regex("""^(\d+(\.\d+)?\s*(g|gm|gms|grams?|kg|kgs|ml|l|ltr|litres?|liters?|pcs?|pieces?|units?|pack|packs|nos|dozen|sachets?|bottles?|cans?|tablets?|capsules?|sheets?|rolls?|serves?|inch|cm|m)\b|\d+\s*[x×]\s*\d+\s*(g|ml|kg|pcs?)\b|qty\.?\s*:?\s*\d+)""", RegexOption.IGNORE_CASE)
    private val unitsCount = Regex("""(\d+)\s*units?\b""", RegexOption.IGNORE_CASE)
    private val timesAtEnd = Regex("""\s*[x×]\s*(\d+)\s*$""", RegexOption.IGNORE_CASE)
    private val timesAtStart = Regex("""^\s*(\d+)\s*[x×]\s+""", RegexOption.IGNORE_CASE)
    /** Icons text recognition picks up before a name: a check mark, a veg dot ("(©)", "V", "@"). */
    private val leadingJunk = Regex("""^(?:[^\p{L}\p{N}(]+|\(\W\)\s*|[A-Za-z]\s+(?=\d+\s*[x×]\s))+""")
    private val cutShort = Regex("""\s*(…|\.{2,})$""")

    private fun isPack(r: Row) = pack.containsMatchIn(r.label)

    /**
     * The items. Each item ends with its pack line ("500 g • 1 unit") where the page has them, and its price is
     * somewhere in those lines: on the first (Zepto, Amazon), the pack line (Blinkit) or between (Flipkart).
     * Pages without pack lines put one item per line ("1 x Gatorade Blue Bolt ₹20").
     */
    private fun items(rows: List<Row>, width: Int): List<Found> {
        if (rows.isEmpty()) return emptyList()
        val column = column(rows)
        val kept = if (column == null) rows else dropPictureText(rows, width, column)
        val tall = kept.map { it.height }.filter { it > 0 }.sorted().let { if (it.isEmpty()) 30 else it[it.size / 2] }
        fun near(a: Row, b: Row) = b.mid - a.mid <= tall * 2.4
        val segments = mutableListOf<List<Row>>()
        if (column != null) {
            // an item's lines start at the names' column; a price alone on its line may sit anywhere
            fun inColumn(r: Row) = abs(r.pieces.first().left - column) <= 40 || (r.hasMoney && r.label.isBlank())
            var cur = mutableListOf<Row>()
            for (r in kept) {
                if (!inColumn(r)) { cur = mutableListOf(); continue }
                if (cur.isNotEmpty() && !near(cur.last(), r)) cur = mutableListOf()   // a gap: what came before is something else
                cur += r
                if (isPack(r)) { segments += cur; cur = mutableListOf() }
            }
            if (cur.isNotEmpty()) segments += cur   // an item cut off at the bottom of the screenshot
        } else {
            var cur: MutableList<Row>? = null
            for (r in kept) {
                if (r.hasMoney && r.label.isNotBlank()) { cur?.let { segments += it }; cur = mutableListOf(r); continue }
                val c = cur ?: continue
                if (near(c.last(), r)) c += r else { segments += c; cur = null }
            }
            cur?.let { segments += it }
        }
        return segments.flatMap { split(it) }.mapNotNull { item(it) }
    }

    /** Two priced lines that each say how many ("Kalakand x 1 ₹250") are two items, the first without a pack line. */
    private fun split(seg: List<Row>): List<List<Row>> {
        val starts = seg.indices.filter { i -> seg[i].amounts.isNotEmpty() && (timesAtEnd.containsMatchIn(seg[i].label) || timesAtStart.containsMatchIn(seg[i].label)) }
        if (starts.size < 2) return listOf(seg)
        return starts.mapIndexed { k, at -> seg.subList(if (k == 0) 0 else at, starts.getOrNull(k + 1) ?: seg.size) }
    }

    /** Where item names start: the left edge of the pack lines ("500 g • 1 unit"), when the page has them. */
    private fun column(rows: List<Row>): Int? {
        val lefts = rows.mapNotNull { r -> r.pieces.firstOrNull { p -> pack.containsMatchIn(p.text.trim()) }?.left }.sorted()
        return if (lefts.isEmpty()) null else lefts[lefts.size / 2]
    }

    /** Text inside product pictures ("Kurkure", "HOOKAH FOIL") sits left of the item names: anything ending before the column. */
    private fun dropPictureText(rows: List<Row>, width: Int, column: Int): List<Row> = rows.mapNotNull { r ->
        val keep = r.pieces.filter { p -> if (p.width > 0) p.left + p.width > column else p.left > column - 40 }
        when {
            keep.isEmpty() -> null
            keep.size == r.pieces.size -> r
            else -> Row(keep, width)
        }
    }

    private fun item(block: List<Row>): Found? {
        val amounts = block.flatMap { it.amounts }
        if (amounts.isEmpty()) return null
        val packRow = block.lastOrNull { isPack(it) }?.takeIf { block.size > 1 }
        val nameRows = block.filter { it !== packRow && it.label.isNotBlank() }
        var name = nameRows.joinToString(" ") { it.label }.replace(leadingJunk, "").trim()
        var qty = block.firstNotNullOfOrNull { it.qty }
        timesAtStart.find(name)?.let { m -> qty = qty ?: m.groupValues[1].toIntOrNull(); name = name.removeRange(m.range).trim() }
        timesAtEnd.find(name)?.let { m -> qty = qty ?: m.groupValues[1].toIntOrNull(); name = name.removeRange(m.range).trim() }
        var size = ""
        packRow?.label?.let { p ->
            var s = p
            unitsCount.find(s)?.let { m -> qty = qty ?: m.groupValues[1].toIntOrNull(); s = s.removeRange(m.range) }
            timesAtEnd.find(s)?.let { m -> qty = qty ?: m.groupValues[1].toIntOrNull(); s = s.removeRange(m.range) }
            size = s.trim().trimEnd('•', '·', '+', '*', ',', '-').trim()
        }
        val cut = cutShort.containsMatchIn(name)
        name = name.replace(cutShort, "").trimEnd('|', ' ', ',', '-').trim()
        if (name.isEmpty()) return null
        val n = qty ?: 1
        val values = amounts.map { it.value }.sorted()
        // two prices: a struck-out MRP beside what you paid (take the lower), or a receipt's unit price and line total
        val price = when {
            values.size == 1 -> values[0]
            n > 1 && abs(values.last() - values.first() * n) < 0.01 -> values.last()
            else -> values.first()
        }
        if (price <= 0) return null
        val mrp = values.last().takeIf { it > price && !(n > 1 && abs(it - price) < 0.01) } ?: 0.0
        val other = amounts.singleOrNull()?.other
        return Found(Item(name = name, amount = price, qty = n, size = size, mrp = mrp, cut = cut), other)
    }

    // ---------- the bill ----------

    private val countWords = Regex("""\b\d+\s*items?\b""", RegexOption.IGNORE_CASE)
    private val itemTotalWords = Regex("""^(items?|item\s*\(s\))\s*(total|bill|value|sub\s*-?total)\b|^selling price\b|^sub\s*-?total\b|^(basket|cart)\s+(total|value)\b""", RegexOption.IGNORE_CASE)
    private val mrpWords = Regex("""^(total\s+)?mrp\b|^listing price\b""", RegexOption.IGNORE_CASE)
    private val totalWords = Regex("""\b(grand total|bill total|total bill|total amount|order total|net payable|amount paid|total payable|to pay|you pay|paid|total)\b""", RegexOption.IGNORE_CASE)
    private val feeWords = Regex("""fee|charge|tax|gst|packaging|discount|coupon|delivery|handling|\btip\b|donation|surge""", RegexOption.IGNORE_CASE)
    private val discountWords = Regex("""discount|coupon|offer|saving|promo|cashback|\boff\b""", RegexOption.IGNORE_CASE)

    private class Bill(val itemTotal: Amount?, val charges: List<Pair<Charge, Double?>>, val paid: Amount?)

    private fun bill(rows: List<Row>): Bill {
        if (rows.isEmpty()) return Bill(null, emptyList(), null)
        moveOffSmallPrint(rows)
        val itemTotalAt = rows.indexOfFirst { it.amounts.isNotEmpty() && itemTotalWords.containsMatchIn(it.label) }
        val paidAt = rows.indexOfLast { it.amounts.isNotEmpty() && totalWords.containsMatchIn(it.label) && !itemTotalWords.containsMatchIn(it.label) }
            .takeIf { it > itemTotalAt }
        val charges = mutableListOf<Pair<Charge, Double?>>()
        val start = if (itemTotalAt >= 0) itemTotalAt + 1 else 0
        for (i in start until (paidAt ?: rows.size)) {
            val r = rows[i]
            if (!r.hasMoney || r.free || mrpWords.containsMatchIn(r.label) || totalWords.containsMatchIn(r.label) || r.label.isBlank()) continue
            val a = pay(r)
            val sign = if (r.negative || discountWords.containsMatchIn(r.label)) -1 else 1
            if (a.value > 0) charges += Charge(chargeLabel(r.mainLabel), sign * a.value) to a.other?.let { sign * it }
        }
        return Bill(rows.getOrNull(itemTotalAt)?.let(::pay), charges, paidAt?.let { pay(rows[it]) })
    }

    /**
     * A bill line's amount can sit level with its small print rather than its label ("You pay" over "Inclusive of
     * taxes", the amount in between). An amount on a row of small print, or on a row of its own, goes to the
     * labelled row beside it that has none.
     */
    private fun moveOffSmallPrint(rows: List<Row>) {
        val heights = rows.map { it.labelHeight }.filter { it > 0 }.sorted()
        if (heights.isEmpty()) return
        val main = heights[heights.size / 2] * 0.8
        val tall = rows.map { it.height }.sorted()[rows.size / 2]
        rows.forEachIndexed { i, r ->
            if (!r.hasMoney || r.labelHeight >= main) return@forEachIndexed
            val to = listOfNotNull(rows.getOrNull(i - 1), rows.getOrNull(i + 1))
                .filter { !it.hasMoney && it.labelHeight >= main && kotlin.math.abs(it.mid - r.mid) <= tall * 1.6 }
                .minByOrNull { kotlin.math.abs(it.mid - r.mid) } ?: return@forEachIndexed
            to.amounts += r.amounts; to.negative = to.negative || r.negative; to.free = to.free || r.free
            r.amounts.clear(); r.free = false
        }
    }

    /** What a bill line comes to: of a struck-out amount and the real one, the lower. */
    private fun pay(r: Row): Amount = r.amounts.minBy { it.value }

    private fun chargeLabel(s: String): String =
        s.split(Regex("""\s*[(|]\s*|\s+-\s+"""))[0].replace(Regex("""[^\p{L}\p{N}.&' ]"""), "").replace(Regex("""\s+"""), " ").trim()
            .ifEmpty { "Charge" }

    // ---------- checking it adds up ----------

    /**
     * When the bill doesn't add up and some numbers had a second reading, try each one: if exactly one change
     * makes it add up, take it, and mark that item as unsure so the review page asks you to look.
     */
    private fun settle(read: ReadOrder): ReadOrder {
        if (read.addsUp || read.items.isEmpty()) return read
        // Some pages show item prices with a discount already taken off (Flipkart's "Other discount"): the items come
        // to the item total less the discounts. Then the discount lines are already counted, and go.
        val discounts = read.charges.filter { it.amount < 0 }
        if (read.itemTotal != null && discounts.isNotEmpty() && abs(read.itemTotal + discounts.sumOf { it.amount } - read.itemsSum) < ReadOrder.TOLERANCE) {
            val netted = read.copy(itemTotal = read.itemsSum, charges = read.charges - discounts.toSet())
            if (netted.addsUp) return netted
        }
        val o = read.others
        val tries = mutableListOf<ReadOrder>()
        o.items.forEach { (i, v) -> tries += read.copy(items = read.items.toMutableList().also { it[i] = it[i].copy(amount = v) }, unsure = read.unsure + i) }
        o.charges.forEach { (i, v) -> tries += read.copy(charges = read.charges.toMutableList().also { it[i] = it[i].copy(amount = v) }) }
        o.itemTotal?.let { tries += read.copy(itemTotal = it) }
        o.paid?.let { tries += read.copy(paid = it) }
        return tries.singleOrNull { it.addsUp } ?: read
    }

    // ---------- about the order ----------

    private val idPattern = Regex("""order\s*(?:id|no\.?|number)?\s*[:#]?\s*#?\s*([A-Z0-9][A-Z0-9-]{5,})""", RegexOption.IGNORE_CASE)
    private val idAlone = Regex("""^#?([A-Z0-9][A-Z0-9-]{5,})""")

    private fun idOf(rows: List<Row>): String {
        rows.forEachIndexed { i, r ->
            idPattern.find(r.text)?.groupValues?.get(1)?.takeIf { s -> s.any { it.isDigit() } }?.let { return it.uppercase() }
            if (Regex("""^order\s*(id|no\.?|number)\s*:?$""", RegexOption.IGNORE_CASE).matches(r.text.trim()))
                rows.getOrNull(i + 1)?.let { n -> idAlone.find(n.text.trim())?.groupValues?.get(1)?.takeIf { s -> s.any { it.isDigit() } }?.let { return it.uppercase() } }
        }
        return ""
    }

    /** Apps whose name, or a word only they use, appears on their order pages. Checked in this order. */
    private val apps = listOf(
        "instamart" to "Swiggy Instamart", "blinkit" to "Blinkit", "zepto" to "Zepto", "swiggy" to "Swiggy",
        "zomato" to "Zomato", "bigbasket|bb now" to "BigBasket", "minutes order|flipkart minutes" to "Flipkart Minutes",
        "flipkart|supercoins" to "Flipkart", "jiomart" to "JioMart", "amazon|\\bprime\\b" to "Amazon", "dmart" to "DMart",
    ).map { (w, name) -> Regex(w, RegexOption.IGNORE_CASE) to name }

    private fun appOf(text: String): String = apps.firstOrNull { it.first.containsMatchIn(text) }?.second.orEmpty()

    private fun paidWithOf(text: String): String = when {
        Regex("""credit\s*(/\s*debit\s*)?card|debit\s*card|\bcard\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Card"
        Regex("""\bupi\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "UPI"
        Regex("""cash on delivery|\bcod\b|\bcash\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Cash"
        else -> ""
    }

    /** A name as a key: lowercase letters and digits, so "Lay's India's Magic Masala" ≈ "LAYS INDIAS MAGIC MASALA". */
    fun key(name: String): String = name.lowercase().replace(Regex("""[^\p{L}\p{N} ]"""), "").replace(Regex("""\s+"""), " ").trim()
}
