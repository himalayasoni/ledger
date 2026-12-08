package com.himalayasoni.ledger.core.statement

import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.EntryType
import com.himalayasoni.ledger.core.scan.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * A real SBI Card statement page (8 Oct – 7 Nov 2026), as shared by Himalaya on 7 Dec 2026, laid out the way
 * text recognition returns a table: each column's cells as separate lines, with their positions.
 */
class StatementTest {
    private val table = listOf(
        Triple("07 Oct 26", "CARD CASHBACK CREDIT", "1,279.00 C"),
        Triple("07 Oct 26", "SBR ANNUAL FEE REVERSA(EXCL TAX 179.82)", "999.00 C"),
        Triple("16 Oct 26", "PAYMENT RECEIVED 000000000EKT59UI1ZO204N", "27,435.00 C"),
        Triple("", "IGST CR @ 18.00%", "179.82 C"),
        Triple("", "TRANSACTIONS FOR HIMALAYA SONI", ""),
        Triple("07 Oct 26", "ZEPTO MARKETPLACE PRIV BANGALORE IN", "363.00 D"),
        Triple("09 Oct 26", "SWIGGY PVT LTD FOOD1 BENGALURU IN", "253.00 D"),
        Triple("09 Oct 26", "BLINKIT GURGAON IN", "500.00 D"),
        Triple("10 Oct 26", "BLINKIT GURGAON IN", "458.00 D"),
        Triple("11 Oct 26", "ZEPTO MARKETPLACE PRIV Bangalore IN", "848.00 D"),
        Triple("12 Oct 26", "AMAZON PAY INDIA PRIVA Bangalore IN", "444.00 D"),
        Triple("13 Oct 26", "thumpN aharashtraind IN (Pay in EMIs)", "17,237.16 D"),
        Triple("13 Oct 26", "ANTHROPIC* CLAUDE SUB ANTHROPIC.COM CA", "2,399.00 D"),
        Triple("14 Oct 26", "ZEPTO MARKETPLACE PRIV BANGALORE IN (Pay in EMIs)", "3,361.00 D"),
        Triple("15 Oct 26", "PHP*Zepto Bengaluru IN", "428.00 D"),
        Triple("15 Oct 26", "Flipkart Internet Pvt Bangalore IN", "428.00 D"),
        Triple("15 Oct 26", "PHP*Zepto Bengaluru IN", "428.00 C"),
        Triple("15 Oct 26", "AMAZON PAY INDIA PRIVA Bangalore IN", "4,994.00 C"),
        Triple("16 Oct 26", "JUBILANT FOODWORKS LTD GURGAON IN (Pay in EMIs)", "2,982.00 D"),
        Triple("18 Oct 26", "ZOMATO GURGAON IN", "142.99 D"),
        Triple("18 Oct 26", "BLINKIT GURGAON IN", "458.00 D"),
        Triple("19 Oct 26", "ZEPTO MARKETPLACE PRIV BANGALORE IN", "516.00 D"),
        Triple("19 Oct 26", "Zepto Bengaluru IN", "219.00 D"),
        Triple("23 Oct 26", "ZEPTO MARKETPLACE PRIV Bangalore IN", "966.00 D"),
        Triple("26 Oct 26", "PYU*ZEPTO MARKETPLACE BANGALORE IN", "458.00 D"),
        Triple("28 Oct 26", "RAZ*Swiggy Bangalore KA IN", "141.00 D"),
        Triple("28 Oct 26", "JUBILANT FOODWORKS LTD GURGAON IN", "690.90 D"),
        Triple("29 Oct 26", "PHP*Zepto Bengaluru IN", "320.00 D"),
        Triple("29 Oct 26", "ZEPTO MARKETPLACE PRIV Bangalore IN", "809.00 D"),
        Triple("29 Oct 26", "ZEPTO MARKETPLACE PRIV Bangalore IN", "428.00 D"),
        Triple("31 Oct 26", "ZEPTO MARKETPLACE PRIV Bangalore IN", "428.00 D"),
        Triple("01 Nov 26", "ZEPTO MARKETPLACE PRIV Bangalore IN", "281.00 D"),
    )

    /** Columns as separate lines, top to bottom; the heading and the period line on top. */
    private val lines: List<OcrLine> = buildList {
        add(OcrLine("Date", 24, 60, 20)); add(OcrLine("Transaction Details", 24, 450, 12)); add(OcrLine("Amount (₹)", 24, 940, 20))
        add(OcrLine("for Statement Period: 08 Oct 26 to 07 Nov 26", 20, 400, 40))
        table.forEachIndexed { i, (d, desc, amt) ->
            val top = 90 + i * 30 + (i % 3) // a pixel or two off, as real text is
            if (d.isNotEmpty()) add(OcrLine(d, 22, 66, top))
            add(OcrLine(desc, 22, 180, top + 1))
            if (amt.isNotEmpty()) add(OcrLine(amt, 22, 920, top))
        }
    }.shuffled(java.util.Random(7)) // the order text recognition returns lines in isn't reliable

    private val scan = StatementReader.read(lines)
    private val cats = listOf("Food", "Groceries", "Shopping", "Transport", "Bills", "Munchies", "Other")

    @Test fun readsEveryRow() {
        assertEquals(31, scan.rows.size) // 32 table rows, less the "TRANSACTIONS FOR" heading
        assertEquals(LocalDate.of(2026, 10, 8), scan.periodStart)
        assertEquals(LocalDate.of(2026, 11, 7), scan.periodEnd)
        val first = scan.rows.first()
        assertEquals(LocalDate.of(2026, 10, 7), first.date); assertEquals(1279.0, first.amount, 0.0); assertTrue(first.credit)
        val igst = scan.rows.first { it.raw.startsWith("IGST") }
        assertEquals(LocalDate.of(2026, 10, 16), igst.date) // no date printed: the row above's
        val emi = scan.rows.first { it.amount == 17237.16 }
        assertTrue(emi.emi); assertFalse(emi.credit); assertFalse(emi.raw.contains("EMI"))
        assertEquals(142.99, scan.rows.first { it.raw.startsWith("ZOMATO") }.amount, 0.0)
    }

    @Test fun cleansNames() {
        assertEquals("Zepto", Merchants.clean("PYU*ZEPTO MARKETPLACE BANGALORE IN"))
        assertEquals("Zepto", Merchants.clean("ZEPTO MARKETPLACE PRIV Bangalore IN"))
        assertEquals("Swiggy", Merchants.clean("RAZ*Swiggy Bangalore KA IN"))
        assertEquals("Domino's", Merchants.clean("JUBILANT FOODWORKS LTD GURGAON IN"))
        assertEquals("Amazon Pay", Merchants.clean("AMAZON PAY INDIA PRIVA Bangalore IN"))
        assertEquals("Claude", Merchants.clean("ANTHROPIC* CLAUDE SUB ANTHROPIC.COM CA"))
        assertEquals("Some Tea Stall", Merchants.clean("SOME TEA STALL PVT LTD MUMBAI IN"))
    }

    @Test fun plansAgainstWhatYouLogged() {
        val day = { d: Int -> LocalDate.of(2026, 10, d) }
        fun e(id: String, d: Int, amt: Double, desc: String, cat: String, type: EntryType = EntryType.SPENT, mode: String = "UPI") =
            Entry(id = id, type = type, amount = amt, date = day(d), description = desc, category = cat, mode = mode, createdAt = 1, updatedAt = 1)
        val logged = listOf(
            e("a", 8, 363.0, "Zepto", "Munchies", mode = "Card"),        // the 7 Oct Zepto, logged a day late: already logged
            e("b", 16, 27435.0, "", "", EntryType.CARD_BILL),            // the bill: already logged
            e("c", 12, 444.0, "Amazon Pay", "Shopping"),
        )
        val plan = planImport(scan, logged, "SBI", cats)
        fun row(raw: String, amt: Double, credit: Boolean = false) = plan.first { it.row.raw.startsWith(raw) && it.row.amount == amt && it.row.credit == credit }

        row("ZEPTO MARKETPLACE PRIV BANGALORE", 363.0).let { assertEquals(RowStatus.LOGGED, it.status); assertFalse(it.include); assertEquals("a", it.matchId) }
        row("PAYMENT RECEIVED", 27435.0, true).let { assertEquals(RowKind.PAYMENT, it.kind); assertEquals(RowStatus.LOGGED, it.status) }
        row("CARD CASHBACK", 1279.0, true).let { assertEquals(RowKind.CASHBACK, it.kind); assertTrue(it.include) }
        row("SBR ANNUAL FEE", 999.0, true).let { assertEquals(RowKind.FEE_CREDIT, it.kind); assertFalse(it.include) }
        row("IGST CR", 179.82, true).let { assertEquals(RowKind.FEE_CREDIT, it.kind) }
        // the 428 Zepto refunded the same day: both cancel out
        row("PHP*Zepto", 428.0, true).let { assertEquals(RowStatus.CANCELLED, it.status) }
        assertEquals(RowStatus.CANCELLED, plan.first { it.row.raw.startsWith("PHP*Zepto") && it.row.date == day(15) && !it.row.credit }.status)
        // Amazon refund of 4,994 is more than the 444 you logged: left for you
        row("AMAZON PAY", 4994.0, true).let { assertEquals(RowStatus.NO_MATCH, it.status); assertFalse(it.include) }
        // new spends: you called Zepto "Munchies", so every Zepto row is Munchies (you taught it); Swiggy is a guess
        row("SWIGGY PVT", 253.0).let { assertEquals(RowStatus.NEW, it.status); assertEquals("Food", it.category); assertEquals(CategorySource.GUESS, it.categorySource) }
        row("ZEPTO MARKETPLACE PRIV Bangalore", 848.0).let { assertEquals("Munchies", it.category); assertEquals(CategorySource.YOU, it.categorySource) }
        row("thumpN", 17237.16).let { assertEquals(CategorySource.NONE, it.categorySource); assertTrue(it.include) }

        val zepto = row("PYU*ZEPTO", 458.0).toEntry("SBI", "x", 5)!!
        assertEquals("Card", zepto.mode); assertEquals("SBI", zepto.card); assertEquals("Zepto", zepto.description)
        assertTrue(zepto.note.startsWith(MerchantMemory.NOTE_PREFIX + "PYU*ZEPTO"))
        assertEquals(EntryType.CARD_BILL, row("PAYMENT RECEIVED", 27435.0, true).copy(status = RowStatus.NEW).toEntry("SBI", "y", 5)!!.type)
    }

    @Test fun learnsWhatYouRenamed() {
        // you imported Jubilant as "Domino's Pizza" in Food once; the next statement remembers
        val past = Entry(
            id = "j", type = EntryType.SPENT, amount = 690.9, date = LocalDate.of(2026, 9, 28), description = "Domino's Pizza", category = "Food",
            note = MerchantMemory.NOTE_PREFIX + "JUBILANT FOODWORKS LTD GURGAON IN", createdAt = 1, updatedAt = 1,
        )
        val plan = planImport(scan, listOf(past), "SBI", cats)
        val j = plan.first { it.row.raw.startsWith("JUBILANT") && it.row.amount == 690.9 }
        assertEquals("Domino's Pizza", j.name); assertEquals("Food", j.category); assertEquals(CategorySource.YOU, j.categorySource)
        // a second import of the same statement finds it imported, not new
        val again = planImport(scan, listOf(past.copy(date = LocalDate.of(2026, 10, 28))), "SBI", cats)
        assertEquals(RowStatus.IMPORTED, again.first { it.row.raw.startsWith("JUBILANT") && it.row.amount == 690.9 }.status)
    }

    @Test fun refundBecomesMoneyBackOnYourSpend() {
        val shoes = Entry(id = "s", type = EntryType.SPENT, amount = 4994.0, date = LocalDate.of(2026, 10, 3), description = "Amazon Pay", category = "Shopping", createdAt = 1, updatedAt = 1)
        val plan = planImport(scan, listOf(shoes), "SBI", cats)
        val r = plan.first { it.row.amount == 4994.0 }
        assertEquals(RowStatus.MONEY_BACK, r.status); assertEquals("s", r.matchId); assertTrue(r.include)
        assertNull(r.toEntry("SBI", "z", 5))
        assertEquals(4994.0, r.applyTo(shoes, "SBI", 5).refund!!.amount, 0.0)
    }

    @Test fun plainLinesWithoutPositions() {
        val s = StatementReader.read(listOf("12/10/2026 SWIGGY BANGALORE 253.00 Dr", "13/10/2026 PAYMENT RECEIVED NEFT 5,000.00 Cr").map { OcrLine(it) })
        assertEquals(2, s.rows.size); assertFalse(s.rows[0].credit); assertTrue(s.rows[1].credit)
        assertEquals(LocalDate.of(2026, 10, 12), s.rows[0].date)
    }

    /** Zepto for groceries, munchies and a gift: no single guess, just the ones you've used, most first. */
    @Test fun aMerchantForManyThings() {
        fun z(id: String, d: Int, cat: String) = Entry(
            id = id, type = EntryType.SPENT, amount = 100.0 + d, date = LocalDate.of(2026, 9, d), description = "Zepto", category = cat,
            note = MerchantMemory.NOTE_PREFIX + "ZEPTO MARKETPLACE PRIV BANGALORE IN", createdAt = d.toLong(), updatedAt = d.toLong(),
        )
        val past = listOf(z("1", 1, "Groceries"), z("2", 2, "Munchies"), z("3", 3, "Groceries"), z("4", 4, "Gifts").copy(description = "Sutta dabbi"))
        val memory = MerchantMemory.from(past)
        val l = memory.lookup("PHP*Zepto Bengaluru IN")!! // a different printed text, the same merchant
        assertEquals("Zepto", l.name) // "Sutta dabbi" described one order, not the shop
        assertTrue(l.mixed); assertEquals(listOf("Groceries", "Gifts", "Munchies"), l.categories)
        val plan = planImport(scan, past, "SBI", cats + "Gifts")
        val row = plan.first { it.row.raw.startsWith("ZEPTO MARKETPLACE PRIV Bangalore") && it.row.amount == 848.0 }
        assertEquals("", row.category); assertEquals(CategorySource.NONE, row.categorySource)
        assertEquals(listOf("Groceries", "Gifts", "Munchies"), row.suggestions)
        // Swiggy, always Food: still a sure thing
        val swiggy = Entry(id = "s", type = EntryType.SPENT, amount = 99.0, date = LocalDate.of(2026, 9, 9), description = "Swiggy", category = "Food", createdAt = 9, updatedAt = 9)
        assertEquals(CategorySource.YOU, planImport(scan, past + swiggy, "SBI", cats).first { it.row.raw.startsWith("SWIGGY") }.categorySource)
    }
}
