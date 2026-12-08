package com.himalayasoni.ledger.core.statement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CsvStatementTest {
    @Test fun cardStatementWithDrCrColumn() {
        val csv = """
            SBI Card statement,,,
            Date,Transaction Details,Amount,Dr/Cr
            07 Oct 26,CARD CASHBACK CREDIT,"1,279.00",C
            07 Oct 26,"ZEPTO MARKETPLACE PRIV BANGALORE IN",363.00,D
            16 Oct 26,PAYMENT RECEIVED 000000000EKT59UI1ZO204N,"27,435.00",C
        """.trimIndent()
        val s = CsvStatement.read(csv)!!
        assertEquals(ScanSource.CARD, s.source)
        assertEquals(3, s.rows.size)
        assertEquals(StatementRow(LocalDate.of(2026, 10, 7), "ZEPTO MARKETPLACE PRIV BANGALORE IN", 363.0, false), s.rows[1])
        assertTrue(s.rows[0].credit); assertEquals(27435.0, s.rows[2].amount, 0.0)
        assertEquals(RowKind.PAYMENT, kindOf(s.rows[2]))
    }

    @Test fun bankWithWithdrawalAndDepositColumns() {
        val csv = "Date,Narration,Chq./Ref.No.,Value Dt,Withdrawal Amt.,Deposit Amt.,Closing Balance\r\n" +
            "05/12/26,UPI-RAMSER-ramser@ptys-PYTM0123456-500,0000123,05/12/26,500.00,,10500.00\r\n" +
            "06/12/26,UPI-MUKESH KUMAR SONI-mks@oksbi,0000124,06/12/26,,1000.00,11500.00\r\n"
        val s = CsvStatement.read(csv)!!
        assertEquals(ScanSource.UPI, s.source)
        assertEquals(listOf(500.0 to false, 1000.0 to true), s.rows.map { it.amount to it.credit })
        assertEquals(LocalDate.of(2026, 12, 5), s.rows[0].date)
    }

    @Test fun paytmStyleSignedAmountsAndTags() {
        val csv = """
            Date,Time,Transaction Details,Other Transaction Details (UPI ID or A/c No),Your Account,Amount,UPI Ref No.,Order ID,Remarks,Tags,Comment
            08/12/2026,11:14:05,Paid to Netrapal,paytmqr@ptys,State Bank Of India - 7458,-25,634211223344,,,#Food,
            06/12/2026,21:02:10,Money sent to Mukesh Kumar Soni,mks@oksbi,State Bank Of India - 7458,"-1,000",634100998877,,,#Money Transfer,
            05/12/2026,10:00:00,Received from Amit,amit@okhdfc,State Bank Of India - 7458,+750,634000112233,,,,
        """.trimIndent()
        val s = CsvStatement.read(csv)!!
        assertEquals(ScanSource.UPI, s.source); assertEquals("Paytm", s.app)
        assertEquals(listOf(25.0, 1000.0, 750.0), s.rows.map { it.amount })
        assertEquals(listOf(false, false, true), s.rows.map { it.credit })
        assertEquals("Food", s.rows[0].tag); assertEquals("Money Transfer", s.rows[1].tag)
        assertEquals("11:14:05", s.rows[0].time)
    }

    @Test fun notAStatement() {
        assertNull(CsvStatement.read("name,phone\nAsha,98765"))
        assertFalse(CsvStatement.parse("a,\"b, c\",\"say \"\"hi\"\"\"").isEmpty())
        assertEquals(listOf("a", "b, c", "say \"hi\""), CsvStatement.parse("a,\"b, c\",\"say \"\"hi\"\"\"").first())
    }

    @Test fun namesFromNarrations() {
        assertEquals("Ramser", Merchants.upiName("UPI-RAMSER-ramser@ptys-PYTM0123456-500"))
        assertEquals("Mukesh Kumar Soni", Merchants.upiName("UPI-MUKESH KUMAR SONI-mks@oksbi"))
        assertEquals("Netrapal", Merchants.upiName("Paid to Netrapal"))
        assertEquals("Amit", Merchants.upiName("Received from Amit"))
    }
}
