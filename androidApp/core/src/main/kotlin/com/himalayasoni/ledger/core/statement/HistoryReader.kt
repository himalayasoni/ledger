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

    private val relative = Regex("""\b(today|yesterday)\b\s*,?\s*(\d{1,2}[:.]\d{2}\s*[ap]\.?m\.?)?""", RegexOption.IGNORE_CASE)
    private val fromTo = Regex("""\s*\b(from|to)\b\s*$""", RegexOption.IGNORE_CASE)
    // the app's own tags; an icon in front of a tag is sometimes read as a stray word ("ek Fuel", "EG Money Transfer")
    private val knownTags = listOf("Money Transfer", "Bill Payments", "Bill Payment", "Recharge", "Groceries", "Shopping", "Services",
        "Food", "Fuel", "Travel", "Entertainment", "Medical", "Health", "Education", "Rent", "Investment", "Insurance", "Transfer", "Others")

    /** A row's date and time: "05 Dec, 06:36 PM", "05 Dec 2026", "Today, 11:14 AM", "Yesterday, 05:38 PM". */
    private fun day(row: String, today: LocalDate, heading: YearMonth?): Pair<LocalDate, String>? {
        relative.find(row)?.let { m ->
            val d = if (m.groupValues[1].equals("today", true)) today else today.minusDays(1)
            return d to time(m.groupValues[2])
        }
        val m = dayLine.find(row) ?: return null
        val mo = month(m.groupValues[2]) ?: return null
        val day = m.groupValues[1].toInt()
        val date = when {
            m.groupValues[3].isNotEmpty() -> runCatching { LocalDate.of(m.groupValues[3].toInt(), mo, day) }.getOrNull()
            heading != null && heading.month == mo -> runCatching { heading.atDay(day) }.getOrNull()
            else -> runCatching { LocalDate.of(today.year, mo, day) }.getOrNull()?.let { if (it.isAfter(today)) it.minusYears(1) else it }
        } ?: return null
        return date to time(m.groupValues[4])
    }

    private fun time(s: String) = s.uppercase().replace(".", "").replace(Regex("""\s+"""), " ").trim()
        .replace(Regex("""(\d)(AM|PM)$"""), "$1 $2")

    private fun isDate(row: String) = relative.containsMatchIn(row) || dayLine.containsMatchIn(row)

    /** A payment as first read, before the amounts are settled (see [settle]). */
    private class Found(
        val date: LocalDate, val time: String, val name: String, val credit: Boolean, val tag: String,
        val whole: String, val paise: String, val sawRupee: Boolean, val signed: Boolean,
    )

    fun read(lines: List<OcrLine>, today: LocalDate): StatementScan {
        val pieces = StatementReader.joinPieces(lines)
        // Avatars and icons in the column left of the text come through as letters ("MS", "d"): drop short pieces
        // that start left of where the dates start. Headings there ("December 2026") are long, so they stay.
        val positioned = lines.any { it.left > 0 }
        val dateLefts = pieces.flatten().filter { isDate(it.text) }.map { it.left }.sorted()
        val textLeft = if (positioned && dateLefts.isNotEmpty()) dateLefts[dateLefts.size / 2] else 0
        val rows = pieces.map { r ->
            r.filterNot { p -> positioned && p.left < textLeft - 40 && p.text.filterNot { it.isWhitespace() }.length <= 3 }
        }.filter { it.isNotEmpty() }
        val texts = rows.map { r -> r.joinToString("  ") { it.text.trim() }.replace(' ', ' ').trim() }
        val app = appNames.firstOrNull { (_, re) -> texts.any { re.containsMatchIn(it) } }?.first
        val found = mutableListOf<Found>()
        var month: YearMonth? = null
        var i = 0
        while (i < texts.size) {
            val row = texts[i]
            heading.find(row)?.let { m -> month(m.groupValues[1])?.let { mo -> month = YearMonth.of(m.groupValues[2].toInt(), mo) } }
            val signed = signedAmount.find(row)
            val plain = if (signed == null) plainAmount.find(row) else null
            val first = (signed?.groupValues?.get(1) ?: plain?.groupValues?.get(1))?.trim()?.trim('|', '·', '-')?.trim()
            if (first.isNullOrBlank() || notName.containsMatchIn(first) || heading.containsMatchIn(first) || first.count { it.isLetter() } < 2) { i++; continue }
            // the date: within the next few lines (a long name wraps onto lines of its own first)
            val dateAt = (i + 1..minOf(i + 4, texts.size - 1)).firstOrNull { isDate(texts[it]) && signedAmount.find(texts[it]) == null }
            if (dateAt == null || (i + 1 until dateAt).any { signedAmount.find(texts[it]) != null }) { i++; continue }
            val (date, at) = day(texts[dateAt], today, month) ?: run { i = dateAt + 1; null } ?: continue
            // the rest of a wrapped name: lines in between that start where the name starts, less the "From" beside them
            var name = first
            val nameLeft = rows[i].first().left
            for (k in i + 1 until dateAt) {
                if (positioned && kotlin.math.abs(rows[k].first().left - nameLeft) > 40) continue
                val more = texts[k].replace(fromTo, "").trim()
                if (more.isEmpty()) continue
                name += if (name.contains(' ')) " $more" else more // a name without spaces was cut mid-word
            }
            val m = signed ?: plain!!
            val tag = texts.getOrNull(dateAt + 1)?.let { tagOf(it) }.orEmpty()
            found += Found(
                date, at, name, signed?.groupValues?.get(2) == "+", tag,
                whole = if (signed != null) m.groupValues[3] else m.groupValues[2],
                paise = if (signed != null) m.groupValues[4] else m.groupValues[3],
                sawRupee = m.value.contains('₹'), signed = signed != null,
            )
            i = if (tag.isNotEmpty()) dateAt + 2 else dateAt + 1
        }
        val misread = misreadRupee(found)
        val out = found.mapNotNull { f ->
            val amount = settle(f, misread)
            if (amount > 0) StatementRow(f.date, f.name, amount, f.credit, time = f.time, tag = f.tag) else null
        }
        return StatementScan(out, source = ScanSource.UPI, app = app)
    }

    /**
     * Which digit this screen's ₹ is being read as, if any. Text recognition reads the same glyph the same way
     * across one screen, so one clear case gives it away: a 4-digit amount with no ₹ and no comma ("-7500"),
     * since the app writes ₹1,000 and up with a comma. Failing that, two or more amounts with no ₹ that all
     * start with the same 7 or 2.
     */
    private fun misreadRupee(found: List<Found>): Char? {
        val bare = found.filter { it.signed && !it.sawRupee }
        bare.firstOrNull { !it.whole.contains(',') && it.whole.length >= 4 && it.whole[0] in "72" }?.let { return it.whole[0] }
        if (bare.size >= 2 && found.none { it.sawRupee }) {
            val d = bare.first().whole[0]
            if (d in "72" && bare.all { it.whole[0] == d && it.whole.length >= 2 }) return d
        }
        return null
    }

    private val grouped = Regex("""^(\d{1,3}|\d{1,2}(,\d{2})*,\d{3})$""")

    /** The amount, with a misread ₹ taken off the front when the rest still reads as an amount. */
    private fun settle(f: Found, misread: Char?): Double {
        var whole = f.whole
        if (misread != null && f.signed && !f.sawRupee && whole.length >= 2 && whole[0] == misread) {
            val rest = whole.drop(1).trimStart(',')
            if (rest.isNotEmpty() && (grouped.matches(rest) || !rest.contains(','))) whole = rest
        }
        return (whole.replace(",", "") + f.paise).toDoubleOrNull() ?: 0.0
    }

    /** The app's tag on the line after the date, if that line is one: "Fuel", "Money Transfer". */
    private fun tagOf(t: String): String? {
        if (t.length !in 2..30 || signedAmount.find(t) != null || plainAmount.find(t) != null || isDate(t)) return null
        knownTags.firstOrNull { t.trim().endsWith(it, ignoreCase = true) }?.let { return it }
        if (t.count { it.isLetter() } < 3 || Regex("""^(from|to)\b""", RegexOption.IGNORE_CASE).containsMatchIn(t)) return null
        return t.replace(Regex("""^[^\p{L}]+"""), "").trim().ifEmpty { null }
    }

    private fun month(s: String): Month? = when (s.lowercase().take(3)) {
        "jan" -> Month.JANUARY; "feb" -> Month.FEBRUARY; "mar" -> Month.MARCH; "apr" -> Month.APRIL; "may" -> Month.MAY
        "jun" -> Month.JUNE; "jul" -> Month.JULY; "aug" -> Month.AUGUST; "sep" -> Month.SEPTEMBER; "oct" -> Month.OCTOBER
        "nov" -> Month.NOVEMBER; "dec" -> Month.DECEMBER; else -> null
    }
}
