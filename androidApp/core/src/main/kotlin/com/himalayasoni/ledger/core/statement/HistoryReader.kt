package com.himalayasoni.ledger.core.statement

import com.himalayasoni.ledger.core.scan.OcrLine
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth

/**
 * Reads a payment app's history list (Paytm "Payment History", and lists shaped like it) into rows.
 *
 * Unlike a card statement, each payment there takes a few lines:
 * ```
 *   RamSer                      - ₹500
 *   05 Dec, 06:36 PM            From [bank]
 *   [Fuel]
 * ```
 * So: a line ending in a signed amount ("- ₹500" out, "+ ₹500" in) starts a payment, its name being the text
 * before it; the next line or two hold the date and time; a short line after that is the app's tag. Dates have
 * no year, so it comes from the nearest month heading above ("December 2026"), or else the latest such date
 * that isn't in the future. Test cases: HistoryReaderTest.
 */
object HistoryReader {
    // "- ₹500", "+₹1,250.50", "-₹25"; text recognition may read the ₹ as Z, %, R or <, so with a sign one such letter is fine
    private val signedAmount = Regex("""^(.*?)\s*([-+–−])\s*[₹Z%R<]?\s*([0-9]{1,3}(?:,[0-9]{2,3})*|[0-9]+)(\.[0-9]{1,2})?\s*$""")
    private val plainAmount = Regex("""^(.*?)\s*₹\s*([0-9]{1,3}(?:,[0-9]{2,3})*|[0-9]+)(\.[0-9]{1,2})?\s*$""")
    private const val MON = """(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*"""
    private val dayLine = Regex("""\b([0-3]?\d)\s+$MON,?\s*(\d{4})?\s*,?\s*(\d{1,2}[:.]\d{2}\s*[ap]\.?m\.?)?""", RegexOption.IGNORE_CASE)
    private val heading = Regex("""^$MON\s+(\d{4})\b""", RegexOption.IGNORE_CASE)
    private val notName = Regex("""^(total|spent|received|balance|payment history|history|from|to|paid|search)\b""", RegexOption.IGNORE_CASE)
    private val appNames = listOf("Paytm" to Regex("pay\\s?t\\s?m", RegexOption.IGNORE_CASE), "PhonePe" to Regex("phone\\s?pe", RegexOption.IGNORE_CASE),
        "Google Pay" to Regex("google\\s*pay|g\\s?pay", RegexOption.IGNORE_CASE))

    fun read(lines: List<OcrLine>, today: LocalDate): StatementScan {
        val rows = StatementReader.joinRows(lines).map { it.replace(' ', ' ').trim() }
        val app = appNames.firstOrNull { (_, re) -> rows.any { re.containsMatchIn(it) } }?.first
        val out = mutableListOf<StatementRow>()
        var month: YearMonth? = null
        var i = 0
        while (i < rows.size) {
            val row = rows[i]
            heading.find(row)?.let { m -> month(m.groupValues[1])?.let { mo -> month = YearMonth.of(m.groupValues[2].toInt(), mo) } }
            val signed = signedAmount.find(row)
            val plain = if (signed == null) plainAmount.find(row) else null
            val name = (signed?.groupValues?.get(1) ?: plain?.groupValues?.get(1))?.trim()?.trim('|', '·', '-')?.trim()
            if (name.isNullOrBlank() || notName.containsMatchIn(name) || heading.containsMatchIn(name) || name.count { it.isLetter() } < 2) { i++; continue }
            // the date: on the next line or the one after
            val dateAt = (i + 1..minOf(i + 2, rows.size - 1)).firstOrNull { dayLine.containsMatchIn(rows[it]) && signedAmount.find(rows[it]) == null }
            if (dateAt == null) { i++; continue }
            val d = dayLine.find(rows[dateAt])!!
            val mo = month(d.groupValues[2])
            if (mo == null) { i++; continue }
            val day = d.groupValues[1].toInt()
            val date = when {
                d.groupValues[3].isNotEmpty() -> runCatching { LocalDate.of(d.groupValues[3].toInt(), mo, day) }.getOrNull()
                month != null && month!!.month == mo -> runCatching { month!!.atDay(day) }.getOrNull()
                else -> runCatching { LocalDate.of(today.year, mo, day) }.getOrNull()?.let { if (it.isAfter(today)) it.minusYears(1) else it }
            }
            if (date == null) { i = dateAt + 1; continue }
            val whole = (signed?.groupValues?.get(3) ?: plain!!.groupValues[2]).replace(",", "")
            val paise = (signed?.groupValues?.get(4) ?: plain!!.groupValues[3])
            val amount = (whole + paise.ifEmpty { "" }).toDoubleOrNull() ?: 0.0
            val credit = signed?.groupValues?.get(2) == "+"
            // the app's tag: a short line after the date that isn't the next payment
            val tag = rows.getOrNull(dateAt + 1)?.takeIf { t ->
                t.length in 2..24 && signedAmount.find(t) == null && plainAmount.find(t) == null && !dayLine.containsMatchIn(t) &&
                    t.count { it.isLetter() } >= 3 && !Regex("""^(from|to)\b""", RegexOption.IGNORE_CASE).containsMatchIn(t)
            }?.replace(Regex("""^[^\p{L}]+"""), "")?.trim().orEmpty()
            if (amount > 0) out += StatementRow(date, name, amount, credit, time = d.groupValues[4].uppercase().replace(".", ""), tag = tag)
            i = if (tag.isNotEmpty()) dateAt + 2 else dateAt + 1
        }
        return StatementScan(out, source = ScanSource.UPI, app = app)
    }

    private fun month(s: String): Month? = when (s.lowercase().take(3)) {
        "jan" -> Month.JANUARY; "feb" -> Month.FEBRUARY; "mar" -> Month.MARCH; "apr" -> Month.APRIL; "may" -> Month.MAY
        "jun" -> Month.JUNE; "jul" -> Month.JULY; "aug" -> Month.AUGUST; "sep" -> Month.SEPTEMBER; "oct" -> Month.OCTOBER
        "nov" -> Month.NOVEMBER; "dec" -> Month.DECEMBER; else -> null
    }
}
