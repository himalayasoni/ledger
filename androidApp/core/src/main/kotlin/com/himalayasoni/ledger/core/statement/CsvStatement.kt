package com.himalayasoni.ledger.core.statement

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/**
 * A statement downloaded as CSV (from a bank, a card, or Paytm's "Download statement"). The text is exact, so
 * nothing is guessed from pixels; only the columns have to be found.
 *
 * 1. The header row is the first row naming a date column and an amount column, in any of the usual words:
 *    Date / Txn Date / Transaction Date; Description / Narration / Particulars / Transaction Details;
 *    Amount, or Debit + Credit (Withdrawal + Deposit), with an optional Dr/Cr or Type column.
 * 2. Each row below: its date (dd/MM/yyyy, dd-MM-yy, 07 Oct 2026, 2026-10-07…), its description, its amount and
 *    direction: Debit/Credit columns, or a Dr/Cr column, or the amount's sign (-25 out, +1,000 in).
 * 3. A Tags column (Paytm's "#Food") becomes the row's tag; a UPI column or mostly-UPI rows make it a UPI list.
 * Test cases: CsvStatementTest.
 */
object CsvStatement {
    fun read(text: String): StatementScan? {
        val rows = parse(text.removePrefix("﻿"))
        val headerAt = rows.indexOfFirst { r -> col(r, dateWords) != null && (col(r, amountWords) != null || col(r, debitWords) != null) }
        if (headerAt < 0) return null
        val h = rows[headerAt].map { it.trim().lowercase() }
        val date = col(h, dateWords)!!
        val desc = col(h, descWords)
        val amount = col(h, amountWords)
        val debit = col(h, debitWords)
        val credit = col(h, creditWords)
        val drcr = col(h, drcrWords)
        val tags = col(h, listOf("tags", "tag", "category"))
        val time = col(h, listOf("time"))
        val out = mutableListOf<StatementRow>()
        for (r in rows.drop(headerAt + 1)) {
            val d = r.getOrNull(date)?.let(::date) ?: continue
            val dr = debit?.let { r.getOrNull(it) }?.let(::money)
            val cr = credit?.let { r.getOrNull(it) }?.let(::money)
            val (value, isCredit) = when {
                dr != null && dr != 0.0 -> kotlin.math.abs(dr) to false
                cr != null && cr != 0.0 -> kotlin.math.abs(cr) to true
                amount != null -> {
                    val raw = r.getOrNull(amount).orEmpty()
                    val v = money(raw) ?: continue
                    val flag = drcr?.let { r.getOrNull(it) }?.trim()?.lowercase().orEmpty()
                    val credit = when {
                        flag.startsWith("cr") || flag == "c" || flag.contains("credit") -> true
                        flag.startsWith("dr") || flag == "d" || flag.contains("debit") -> false
                        Regex("""\b(cr|c)\.?\s*$""", RegexOption.IGNORE_CASE).containsMatchIn(raw) -> true
                        raw.trim().startsWith("+") -> true
                        else -> false // "-25", or a plain number: money out
                    }
                    kotlin.math.abs(v) to credit
                }
                else -> continue
            }
            if (value <= 0) continue
            val description = desc?.let { r.getOrNull(it) }?.trim().orEmpty().ifEmpty { "Payment" }
            val tag = tags?.let { r.getOrNull(it) }?.trim()?.removePrefix("#")?.split(Regex("""\s*#"""))?.firstOrNull()?.trim().orEmpty()
            out += StatementRow(d, description, value, isCredit, time = time?.let { r.getOrNull(it) }?.trim().orEmpty(), tag = tag)
        }
        if (out.isEmpty()) return null
        val all = text.lowercase()
        val upi = h.any { "upi" in it } || out.count { "upi" in it.raw.lowercase() } * 2 > out.size
        val app = when { "paytm" in all -> "Paytm"; "phonepe" in all -> "PhonePe"; "google pay" in all || "gpay" in all -> "Google Pay"; else -> "bank" }
        return StatementScan(out, source = if (upi) ScanSource.UPI else ScanSource.CARD, app = if (upi) app else null)
    }

    private val dateWords = listOf("transaction date", "txn date", "tran date", "date")
    private val descWords = listOf("transaction details", "description", "narration", "particulars", "details", "merchant", "remarks", "name")
    private val amountWords = listOf("amount (inr)", "amount(inr)", "amount (₹)", "amount (rs)", "transaction amount", "amount")
    private val debitWords = listOf("debit amount", "withdrawal amt", "withdrawal amount", "withdrawal", "debit", "dr amount")
    private val creditWords = listOf("credit amount", "deposit amt", "deposit amount", "deposit", "credit", "cr amount")
    private val drcrWords = listOf("dr/cr", "cr/dr", "debit/credit", "transaction type", "type")

    /** The column whose header is one of [words] (the earlier word wins: "transaction date" over "value date"). */
    private fun col(header: List<String>, words: List<String>): Int? {
        val h = header.map { it.trim().lowercase() }
        for (w in words) {
            h.indexOfFirst { it == w }.takeIf { it >= 0 }?.let { return it }
        }
        for (w in words) {
            h.indexOfFirst { it.startsWith(w) && !it.startsWith("value") }.takeIf { it >= 0 }?.let { return it }
        }
        return null
    }

    /** "1,279.00", "₹ 25", "-25", "+1,000", "17,237.16 Dr" → the number, signed if it was. */
    internal fun money(s: String): Double? {
        val t = s.replace(Regex("""[₹,\s]|rs\.?|inr|dr\.?$|cr\.?$""", RegexOption.IGNORE_CASE), "")
        if (t.isEmpty() || t == "-" ) return null
        return t.toDoubleOrNull()
    }

    private val formats: List<DateTimeFormatter> = listOf(
        "d/M/uuuu", "d-M-uuuu", "d.M.uuuu", "d/M/uu", "d-M-uu", "uuuu-M-d", "d MMM uuuu", "d-MMM-uuuu", "d MMM uu", "d-MMM-uu",
        "d MMM, uuuu", "MMM d, uuuu", "d MMMM uuuu",
    ).map { DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH) }

    internal fun date(s: String): LocalDate? {
        val t = s.trim().substringBefore(' ').let { first -> if (first.count { it == '/' || it == '-' } == 2 && first.length >= 6) first else s.trim() }
            .replace(Regex("""\s+\d{1,2}:\d{2}.*$"""), "")
        for (f in formats) runCatching { return LocalDate.parse(t, f) }
        return null
    }

    /** CSV rows: commas, quotes ("a, b" and "" inside quotes), and \n or \r\n line ends. */
    internal fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == ',' -> { row += cell.toString(); cell.clear() }
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && text.getOrNull(i + 1) == '\n') i++
                    row += cell.toString(); cell.clear()
                    if (row.any { it.isNotBlank() }) rows += row
                    row = mutableListOf()
                }
                else -> cell.append(ch)
            }
            i++
        }
        row += cell.toString()
        if (row.any { it.isNotBlank() }) rows += row
        return rows
    }
}
