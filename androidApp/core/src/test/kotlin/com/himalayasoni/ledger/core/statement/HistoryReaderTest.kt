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

    /** Paytm history on 8 Dec 2026: "Today"/"Yesterday" dates, a name wrapped over three lines, the ₹ read as a 7, icons read as letters. */
    @Test fun todayYesterdayWrappedNamesAndMisreads() {
        val day = LocalDate.of(2026, 12, 8)
        val screen = listOf(
            l("Payment History", 145, 140, 52), l("December 2026", 52, 315, 40), l("Total Spent", 745, 285, 34), l("₹7,087", 800, 340, 40),
            l("Netrapal", 277, 478), l("- ₹25", 892, 475), l("Today, 11:14 AM", 277, 545, 34), l("From", 850, 535, 34), l("Food", 343, 605, 30),
            l("Netrapal", 277, 746), l("- ₹25", 892, 743), l("Yesterday, 05:38 PM", 277, 813, 34), l("From", 850, 803, 34), l("Food", 343, 873, 30),
            l("AVALIFESTYLEPRODUCTS", 277, 1013), l("- ₹684", 863, 1010), l("andSERVICESPRIVATELIMI", 277, 1073), l("From", 850, 1071, 34),
            l("TED", 277, 1133), l("Yesterday, 11:24 AM", 277, 1200, 34), l("Services", 343, 1261, 30),
            l("Mukesh Kumar Soni", 277, 1401), l("- ₹1,000", 835, 1398), l("06 Dec, 09:02 PM", 277, 1468, 34), l("From", 850, 1458, 34), l("EG Money Transfer", 300, 1528, 30),
            l("QD", 277, 1669), l("- ₹1,288", 835, 1666), l("05 Dec, 10:09 PM", 277, 1736, 34), l("From", 850, 1726, 34), l("Food", 343, 1796, 30),
            l("RamSer", 277, 1937), l("-7500", 865, 1934), l("05 Dec, 06:36 PM", 277, 2004, 34), l("From", 850, 1994, 34), l("ek Fuel", 300, 2064, 30),
            l("Paytm | Powered by UPI", 410, 2235, 28),
        ).shuffled(java.util.Random(11))
        val s = HistoryReader.read(screen, day)
        assertEquals(6, s.rows.size)
        assertEquals(LocalDate.of(2026, 12, 8), s.rows.first { it.time == "11:14 AM" }.date)
        assertEquals(LocalDate.of(2026, 12, 7), s.rows.first { it.time == "05:38 PM" }.date)
        val ava = s.rows.first { it.amount == 684.0 }
        assertEquals("AVALIFESTYLEPRODUCTSandSERVICESPRIVATELIMITED", ava.raw); assertEquals(LocalDate.of(2026, 12, 7), ava.date); assertEquals("Services", ava.tag)
        assertEquals(500.0, s.rows.first { it.raw == "RamSer" }.amount, 0.0) // ₹ read as 7: no ₹, no comma, 4 digits
        assertEquals("Fuel", s.rows.first { it.raw == "RamSer" }.tag)
        assertEquals("Money Transfer", s.rows.first { it.raw == "Mukesh Kumar Soni" }.tag)
        assertEquals("Avalifestyleproducts and Services", Merchants.upiName(ava.raw)) // the words run together on screen; rename it once and it sticks
        assertEquals("RamSer", Merchants.upiName("RamSer"))
        assertEquals("QD", Merchants.upiName("QD"))
    }

    @Test fun commentAndSharing() {
        val s = HistoryReader.read(screen, today)
        val qd = planImport(s, emptyList(), "", listOf("Food")).first { it.row.raw == "RamSer" }
            .copy(comment = "Bike petrol", withPeople = listOf("Rahul", " rahul ", ""))
        val e = qd.toEntry("", "id", 5)!!
        assertEquals("Bike petrol · From Paytm history: RamSer", e.note)
        assertEquals(listOf("Rahul"), e.withPeople); assertTrue(e.includesMe)
        // still recognised as imported, and still teaches the name, with your comment in front
        val again = planImport(s, listOf(e.copy(description = "Petrol", category = "Food")), "", listOf("Food"))
        assertEquals(RowStatus.IMPORTED, again.first { it.row.raw == "RamSer" }.status)
        assertEquals("Petrol", again.first { it.row.raw == "RamSer" && it.status == RowStatus.IMPORTED }.name)
    }

    /**
     * The same screen read again on 8 Dec at 12:07: this phone reads every ₹ as a 7 ("-725" for ₹25, "-7684",
     * "-71,000"), and the avatars come through as text ("MS", a person icon as "d" and "o").
     */
    @Test fun rupeeReadAsSevenAndAvatarsAsText() {
        val day = LocalDate.of(2026, 12, 8)
        val screen = listOf(
            l("Balance & History", 145, 140, 52), l("₹500", 930, 140, 40), l("December 2026", 90, 375, 40), l("Total Spent", 705, 345, 34), l("₹7,087", 760, 400, 40),
            l("Netrapal", 277, 543), l("-725", 892, 540), l("Today, 11:14 AM", 277, 610, 34), l("From", 850, 600, 34), l("Food", 343, 670, 30),
            l("Netrapal", 277, 811), l("-725", 892, 808), l("Yesterday, 05:38 PM", 277, 878, 34), l("From", 850, 868, 34), l("Food", 343, 938, 30),
            l("d", 140, 1085, 30), l("AVALIFESTYLEPRODUCTS", 277, 1078), l("- 7684", 863, 1075), l("o", 150, 1130, 30),
            l("andSERVICESPRIVATELIMI", 277, 1138), l("From", 850, 1136, 34), l("TED", 277, 1198), l("Yesterday, 11:24 AM", 277, 1265, 34), l("Services", 343, 1326, 30),
            l("Mukesh Kumar Soni", 277, 1466), l("- 71,000", 835, 1463), l("MS", 125, 1500, 36), l("06 Dec, 09:02 PM", 277, 1533, 34), l("From", 850, 1523, 34),
            l("Money Transfer", 343, 1593, 30),
            l("QD", 277, 1734), l("- 71,288", 835, 1731), l("05 Dec, 10:09 PM", 277, 1801, 34), l("From", 850, 1791, 34), l("Food", 343, 1861, 30),
            l("RamSer", 277, 2002), l("- 7500", 865, 1999), l("05 Dec, 06:36 PM", 277, 2069, 34), l("From", 850, 2059, 34), l("Fuel", 343, 2129, 30),
        ).shuffled(java.util.Random(5))
        val s = HistoryReader.read(screen, day)
        assertEquals(listOf(25.0, 25.0, 684.0, 1000.0, 1288.0, 500.0), s.rows.sortedByDescending { it.date }.let { rows ->
            listOf("Netrapal" to day, "Netrapal" to day.minusDays(1)).map { (n, d) -> rows.first { it.raw == n && it.date == d }.amount } +
                listOf(684.0, 1000.0, 1288.0, 500.0).map { a -> rows.first { it.amount == a }.amount }
        })
        assertEquals("Mukesh Kumar Soni", s.rows.first { it.amount == 1000.0 }.raw)
        assertEquals("AVALIFESTYLEPRODUCTSandSERVICESPRIVATELIMITED", s.rows.first { it.amount == 684.0 }.raw)
    }

    /** A phone that reads the ₹ properly keeps a real ₹725. */
    @Test fun aRealSevenStays() {
        val screen = listOf(
            l("Swiggy", 277, 500), l("- ₹725", 880, 497), l("05 Dec, 08:00 PM", 277, 567, 34), l("Food", 343, 627, 30),
            l("Ola", 277, 768), l("- ₹2,250", 850, 765), l("04 Dec, 09:00 AM", 277, 835, 34), l("Travel", 343, 895, 30),
        )
        val s = HistoryReader.read(screen, today)
        assertEquals(listOf(725.0, 2250.0), s.rows.map { it.amount })
    }

    /** Mixed on one screen (seen 8 Dec, 12:26): some ₹ read right, others as a 7, with no other clue. */
    @Test fun rupeeReadAsSevenOnSomeRowsOnly() {
        val screen = listOf(
            l("Netrapal", 277, 543), l("-725", 892, 540), l("Today, 11:14 AM", 277, 610, 34), l("Food", 343, 670, 30),
            l("Mukesh Kumar Soni", 277, 811), l("- ₹1,000", 835, 808), l("06 Dec, 09:02 PM", 277, 878, 34), l("Money Transfer", 343, 938, 30),
            l("QD", 277, 1079), l("- 71,288", 835, 1076), l("05 Dec, 10:09 PM", 277, 1146, 34), l("Food", 343, 1206, 30),
            l("Tea", 277, 1347), l("- 230", 892, 1344), l("04 Dec, 10:09 AM", 277, 1414, 34), l("Food", 343, 1474, 30),
        )
        val s = HistoryReader.read(screen, LocalDate.of(2026, 12, 8))
        assertEquals(listOf(25.0, 1000.0, 1288.0, 30.0), s.rows.map { it.amount })
        assertTrue(s.text.any { it.contains("-725") }) // what was read is kept for "Show what Ledger read"
    }

    /** When the phone checked the characters against the image, a real ₹725 stays and a ₹ put back reads right. */
    @Test fun checkedDigitsAreTrusted() {
        fun c(t: String, left: Int, top: Int, h: Int = 40) = OcrLine(t, h, left, top, digitsChecked = true)
        val screen = listOf(
            l("Swiggy", 277, 500), c("-725", 880, 497), l("05 Dec, 08:00 PM", 277, 567, 34), l("Food", 343, 627, 30),  // checked: a real 7
            l("Netrapal", 277, 768), c("- ₹25", 880, 765), l("04 Dec, 09:00 AM", 277, 835, 34), l("Food", 343, 895, 30), // checked: ₹ put back
            l("Tea", 277, 1036), l("-730", 880, 1033), l("03 Dec, 09:00 AM", 277, 1103, 34), l("Food", 343, 1163, 30),  // not checked: a guess
        )
        val s = HistoryReader.read(screen, today)
        assertEquals(listOf(725.0, 25.0, 30.0), s.rows.map { it.amount })
        assertEquals(listOf(false, false, true), s.rows.map { it.unsure })
    }
}
