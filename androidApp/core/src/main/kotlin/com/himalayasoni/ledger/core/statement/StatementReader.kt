package com.himalayasoni.ledger.core.statement

import com.himalayasoni.ledger.core.scan.OcrLine
import java.time.LocalDate
import java.time.Month
import kotlin.math.abs

/** One transaction line of a card statement, as printed. */
data class StatementRow(
    val date: LocalDate,
    val raw: String,          // the description as printed, e.g. "PYU*ZEPTO MARKETPLACE BANGALORE IN"
    val amount: Double,
    val credit: Boolean,      // C / Cr: money onto the card (payment, refund, cashback)
    val emi: Boolean = false, // "(Pay in EMIs)": turned into instalments
    val time: String = "",    // a payment app's history shows the time ("06:36 PM"): tells apart three ₹25 teas on one day
    val tag: String = "",     // the app's own category tag ("Fuel", "Food", "Money Transfer")
    val unsure: Boolean = false, // the amount had a ₹ read as a digit that couldn't be checked against the image: check it
)

/** Where the rows came from: a card statement (card spends) or a payment app's history (UPI). */
enum class ScanSource { CARD, UPI }

data class StatementScan(
    val rows: List<StatementRow>,
    val periodStart: LocalDate? = null,
    val periodEnd: LocalDate? = null,
    val source: ScanSource = ScanSource.CARD,
    val app: String? = null, // "Paytm" for a payment history
    val text: List<String> = emptyList(), // the rows of text as read, for "Show what Ledger read" on the review page
) {
    companion object {
        /**
         * Several screenshots (or slices of one tall screenshot) of the same list overlap, so a row can appear in
         * two of them. Each distinct row is kept as many times as the most any one image shows it: the overlap
         * counts once, while three real ₹25 teas on one day (one image showing all three) stay three.
         */
        fun merge(scans: List<StatementScan>): StatementScan {
            val withRows = scans.filter { it.rows.isNotEmpty() }
            if (withRows.isEmpty()) return scans.firstOrNull() ?: StatementScan(emptyList())
            val main = withRows.groupBy { it.source }.maxByOrNull { (_, l) -> l.sumOf { it.rows.size } }!!.value
            fun key(r: StatementRow) = listOf(r.date, r.raw.lowercase().filter { it.isLetterOrDigit() }, r.amount, r.credit, r.time)
            val most = LinkedHashMap<List<Any>, Pair<StatementRow, Int>>()
            for (scan in main) {
                scan.rows.groupBy(::key).forEach { (k, l) ->
                    val had = most[k]
                    if (had == null || had.second < l.size) most[k] = l.first() to l.size
                }
            }
            val rows = most.values.flatMap { (r, n) -> List(n) { r } }.sortedBy { it.date } // stable: same-day order kept
            return StatementScan(
                rows, main.firstNotNullOfOrNull { it.periodStart }, main.firstNotNullOfOrNull { it.periodEnd },
                main.first().source, main.firstNotNullOfOrNull { it.app }, main.flatMap { it.text },
            )
        }
    }
}

/**
 * Reads card statement text (from screenshots of the emailed PDF or the card app) into rows.
 *
 * 1. **Rebuild the rows.** Text recognition returns a table's columns as separate lines (dates, descriptions,
 *    amounts), so lines whose middles sit at the same height are joined left to right.
 * 2. **Read each row**: a date at the start ("07 Oct 26", "07/10/2026"), an amount with paise at the end
 *    ("1,279.00"), then C/Cr or D/Dr. A row with no date (SBI's "IGST CR @ 18%") takes the date above it.
 * 3. **Skip** headings and totals.
 * Test cases: StatementReaderTest, from a real SBI Card statement.
 */
object StatementReader {
    private const val MON = """(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*"""
    private val wordDate = Regex("""^([0-3]?\d)[ \-/.]?$MON[ \-/.,]*('?\d{2}|\d{4})\b""", RegexOption.IGNORE_CASE)
    private val numDate = Regex("""^([0-3]?\d)[/\-.]([01]?\d)[/\-.](\d{2}|\d{4})\b""")
    private val amountAtEnd = Regex("""(?:₹|rs\.?|inr)?\s*([0-9]{1,3}(?:,[0-9]{2,3})*|[0-9]+)\.([0-9]{2})\s*(cr|dr|c|d)?\.?\s*$""", RegexOption.IGNORE_CASE)
    private val creditWords = Regex("""payment\s+received|payment.*thank|cashback|reversa|refund|\bcr\b|credit""", RegexOption.IGNORE_CASE)
    private val emiWords = Regex("""\(?\s*pay\s+in\s+emis?\s*\)?|\bemi\b""", RegexOption.IGNORE_CASE)
    private val skip = Regex(
        """^(date|transaction details|amount|transactions? for|opening balance|closing balance|previous balance|total|minimum amount|""" +
            """payment due|credit limit|available|statement|page \d|reward|sub ?total|\(?[₹`]\)?$)""",
        RegexOption.IGNORE_CASE,
    )
    private val period = Regex(
        """(\d{1,2}\s*$MON\s*\d{2,4}|\d{1,2}[/\-.]\d{1,2}[/\-.]\d{2,4})\s*(?:to|-|–)\s*(\d{1,2}\s*$MON\s*\d{2,4}|\d{1,2}[/\-.]\d{1,2}[/\-.]\d{2,4})""",
        RegexOption.IGNORE_CASE,
    )

    fun read(lines: List<OcrLine>): StatementScan {
        val rows = joinRows(lines)
        var start: LocalDate? = null
        var end: LocalDate? = null
        val out = mutableListOf<StatementRow>()
        var lastDate: LocalDate? = null
        for (text in rows) {
            if (start == null && Regex("period|statement", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                // group 1 is the first date, group 3 the second (2 and 4 are their month names)
                period.find(text)?.let { m -> start = date(m.groupValues[1]); end = date(m.groupValues[3]) }
                if (start != null) continue
            }
            val row = text.replace(' ', ' ').trim()
            val amountM = amountAtEnd.find(row) ?: continue
            val dateM = wordDate.find(row) ?: numDate.find(row)
            val d = dateM?.let { date(it.value) }
            val body = row.substring(dateM?.range?.last?.plus(1) ?: 0, amountM.range.first).trim().trim('|', '-', ':').trim()
            if (body.isBlank() || skip.containsMatchIn(body)) continue
            val on = d ?: lastDate ?: continue
            lastDate = on
            val amount = (amountM.groupValues[1].replace(",", "") + "." + amountM.groupValues[2]).toDouble()
            if (amount <= 0) continue
            val flag = amountM.groupValues[3].lowercase()
            val credit = when (flag) {
                "c", "cr" -> true
                "d", "dr" -> false
                else -> creditWords.containsMatchIn(body)
            }
            val emi = emiWords.containsMatchIn(body)
            out += StatementRow(on, body.replace(emiWords, "").replace(Regex("""\s{2,}"""), " ").trim(), amount, credit, emi)
        }
        return StatementScan(out, start, end, text = rows)
    }

    /** Lines at the same height become one row, left to right. Without positions, each line is a row. */
    internal fun joinRows(lines: List<OcrLine>): List<String> =
        joinPieces(lines).map { r -> r.joinToString("  ") { it.text.trim() } }

    /** The same rows, each as its pieces left to right (so a reader can drop a column, like the icons). */
    internal fun joinPieces(lines: List<OcrLine>): List<List<OcrLine>> {
        val ls = lines.filter { it.text.isNotBlank() }
        if (ls.none { it.top > 0 || it.left > 0 }) return ls.map { listOf(it) }
        val tall = ls.map { it.height }.filter { it > 0 }.sorted().let { if (it.isEmpty()) 20 else it[it.size / 2] }
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (l in ls.sortedBy { it.top + it.height / 2 }) {
            val mid = l.top + l.height / 2
            val row = rows.lastOrNull()?.takeIf { r -> abs(r.map { it.top + it.height / 2 }.average() - mid) < tall * 0.6 }
            if (row != null) row += l else rows += mutableListOf(l)
        }
        return rows.map { r -> r.sortedBy { it.left } }
    }

    private val months = mapOf(
        "jan" to Month.JANUARY, "feb" to Month.FEBRUARY, "mar" to Month.MARCH, "apr" to Month.APRIL, "may" to Month.MAY,
        "jun" to Month.JUNE, "jul" to Month.JULY, "aug" to Month.AUGUST, "sep" to Month.SEPTEMBER, "oct" to Month.OCTOBER,
        "nov" to Month.NOVEMBER, "dec" to Month.DECEMBER,
    )

    internal fun date(s: String): LocalDate? {
        val t = s.trim()
        val y = { v: String -> v.trimStart('\'').toInt().let { if (it < 100) 2000 + it else it } }
        wordDate.find(t)?.let { m ->
            val mon = months[m.groupValues[2].lowercase().take(3)] ?: return null
            return runCatching { LocalDate.of(y(m.groupValues[3]), mon, m.groupValues[1].toInt()) }.getOrNull()
        }
        numDate.find(t)?.let { m ->
            return runCatching { LocalDate.of(y(m.groupValues[3]), m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()
        }
        return null
    }
}
