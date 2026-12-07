package com.himalayasoni.ledger.core.statement

import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.EntryType
import com.himalayasoni.ledger.core.scan.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Paytm's Payment History, as shared by Himalaya on 7 Dec 2026, laid out as text recognition returns it. */
class HistoryReaderTest {
    private val today = LocalDate.of(2026, 12, 7)
    private fun l(t: String, left: Int, top: Int, h: Int = 40) = OcrLine(t, h, left, top)
    private val screen = listOf(
        l("16:22", 60, 30, 34), l("92", 950, 30, 30),
        l("Payment History", 145, 140, 52),
        l("December 2026", 52, 315, 40), l("Total Spent", 745, 285, 34), l("₹7,037", 800, 340, 40),
        l("RamSer", 277, 428), l("- ₹500", 863, 425), l("05 Dec, 06:36 PM", 277, 495, 34), l("From", 850, 485, 34), l("Fuel", 343, 558, 30),
        l("Suraj", 277, 695), l("- ₹60", 890, 692), l("05 Dec, 03:13 PM", 277, 763, 34), l("From", 850, 753, 34), l("Money Transfer", 343, 826, 30),
        l("Netrapal", 277, 963), l("- ₹25", 892, 960), l("04 Dec, 06:32 PM", 277, 1031, 34), l("From", 850, 1021, 34), l("Food", 343, 1094, 30),
        l("Netrapal", 277, 1231), l("- ₹25", 892, 1228), l("04 Dec, 04:26 PM", 277, 1299, 34), l("From", 850, 1289, 34), l("Food", 343, 1362, 30),
        l("Netrapal", 277, 1499), l("- ₹25", 892, 1496), l("04 Dec, 01:46 PM", 277, 1567, 34), l("From", 850, 1557, 34), l("Food", 343, 1630, 30),
        l("Pacific Jasola", 277, 1767), l("- ₹30", 890, 1764), l("03 Dec, 08:27 PM", 277, 1835, 34), l("From", 850, 1825, 34), l("Food", 343, 1898, 30),
        l("Netrapal", 277, 2035), l("- ₹25", 892, 2032), l("03 Dec, 03:50 PM", 277, 2103, 34), l("From", 850, 2093, 34), l("Food", 343, 2166, 30),
        l("Paytm | Powered by UPI", 410, 2235, 28),
    ).shuffled(java.util.Random(3))

    @Test fun readsPaytmHistory() {
        val s = HistoryReader.read(screen, today)
        assertEquals(ScanSource.UPI, s.source); assertEquals("Paytm", s.app)
        assertEquals(7, s.rows.size)
        val ram = s.rows.first()
        assertEquals("RamSer", ram.raw); assertEquals(500.0, ram.amount, 0.0); assertFalse(ram.credit)
        assertEquals(LocalDate.of(2026, 12, 5), ram.date); assertEquals("06:36 PM", ram.time); assertEquals("Fuel", ram.tag)
        assertEquals(4, s.rows.count { it.raw == "Netrapal" })
        assertEquals(3, s.rows.count { it.raw == "Netrapal" && it.date == LocalDate.of(2026, 12, 4) })
        assertEquals("Money Transfer", s.rows.first { it.raw == "Suraj" }.tag)
    }

    @Test fun overlappingScreenshotsCountOnce() {
        val s = HistoryReader.read(screen, today)
        // a second screenshot scrolled a little: the last three payments again, plus an older one
        val more = s.copy(rows = s.rows.takeLast(3) + StatementRow(LocalDate.of(2026, 12, 2), "Ola", 180.0, false, time = "09:00 AM"))
        val merged = StatementScan.merge(listOf(s, more))
        assertEquals(8, merged.rows.size)
        assertEquals(3, merged.rows.count { it.raw == "Netrapal" && it.date == LocalDate.of(2026, 12, 4) })
    }

    @Test fun plansPaytmHistory() {
        val s = HistoryReader.read(screen, today)
        val tea = Entry(id = "t", type = EntryType.SPENT, amount = 25.0, date = LocalDate.of(2026, 12, 4), description = "Chai", category = "Munchies", mode = "UPI", createdAt = 1, updatedAt = 1)
        val plan = planImport(s, listOf(tea), "", listOf("Food", "Transport", "Munchies", "Other"))
        assertEquals(1, plan.count { it.status == RowStatus.LOGGED }) // you logged one of the three teas
        assertEquals(2, plan.count { it.status == RowStatus.NEW && it.row.raw == "Netrapal" && it.row.date == LocalDate.of(2026, 12, 4) })
        val ram = plan.first { it.row.raw == "RamSer" }
        assertEquals("Transport", ram.category) // Paytm's "Fuel"
        val suraj = plan.first { it.row.raw == "Suraj" }
        assertEquals("", suraj.category); assertTrue(suraj.include)
        val e = ram.toEntry("", "id", 5)!!
        assertEquals("UPI", e.mode); assertEquals("", e.card); assertEquals("From Paytm history: RamSer", e.note)
        // and next time, RamSer is remembered from that note
        val again = planImport(s, listOf(e.copy(description = "Petrol", category = "Transport")), "", listOf("Transport"))
        assertEquals(RowStatus.IMPORTED, again.first { it.row.raw == "RamSer" }.status)
        assertEquals("Petrol", again.first { it.row.raw == "RamSer" }.name)
    }
}
