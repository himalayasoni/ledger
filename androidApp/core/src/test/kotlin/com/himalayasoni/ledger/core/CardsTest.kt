package com.himalayasoni.ledger.core

import com.himalayasoni.ledger.core.domain.cardDues
import com.himalayasoni.ledger.core.domain.cost
import com.himalayasoni.ledger.core.domain.outAndIn
import com.himalayasoni.ledger.core.domain.refundsAwaited
import com.himalayasoni.ledger.core.domain.spentIn
import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.EntryType
import com.himalayasoni.ledger.core.model.Refund
import com.himalayasoni.ledger.core.model.RefundStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CardsTest {
    private val today = LocalDate.parse("2026-11-09")
    private var t = 0L
    private fun e(type: EntryType, amount: Double, mode: String = "UPI", card: String = "", refund: Refund? = null) =
        Entry(id = "e${++t}", type = type, amount = amount, date = today, mode = mode, card = card, refund = refund, createdAt = t, updatedAt = t)

    @Test fun `a confirmed refund lowers spending straight away and shows as awaited`() {
        val ticket = e(EntryType.SPENT, 1500.0, refund = Refund(1320.0, RefundStatus.AWAITED, today.minusDays(9)))
        assertEquals(180.0, ticket.cost(), 0.0)
        assertEquals(180.0, listOf(ticket).spentIn(YearMonth.from(today)), 0.0)
        val awaited = listOf(ticket).refundsAwaited(today).single()
        assertEquals(1320.0, awaited.amount, 0.0); assertEquals(9, awaited.days)
    }

    @Test fun `card bills are not spending`() {
        val list = listOf(e(EntryType.SPENT, 2500.0, "Card", "HDFC"), e(EntryType.CARD_BILL, 2500.0, card = "HDFC"))
        assertEquals(2500.0, list.spentIn(YearMonth.from(today)), 0.0)
        assertEquals(2500.0, list.outAndIn().first, 0.0)
    }

    @Test fun `card due counts charges, refunds back to the card, and bills`() {
        val list = listOf(
            e(EntryType.SPENT, 3000.0, "Card", "HDFC"),
            e(EntryType.SPENT, 1000.0, "Card", "HDFC", Refund(400.0, RefundStatus.RECEIVED, today, today, "Card", "HDFC")),
            e(EntryType.SPENT, 500.0, "Card", "SBI"),
            e(EntryType.CARD_BILL, 2000.0, card = "HDFC"),
            e(EntryType.CARD_BILL, 900.0, card = "SBI"),
        )
        val dues = list.cardDues().associateBy { it.name }
        assertEquals(1600.0, dues["HDFC"]!!.due, 0.0)          // 3000 + 1000 − 400 − 2000
        assertEquals(0.0, dues["SBI"]!!.due, 0.0)
        assertEquals(400.0, dues["SBI"]!!.notLogged, 0.0)      // paid 900 for 500 of logged spends
    }

    /** Paying for a friend's order on your card is lending them money, and it's on the card's bill all the same. */
    @Test fun lentOnACardCountsOnTheCard() {
        val list = listOf(
            e(EntryType.SPENT, 500.0, "Card", "SBI"),
            e(EntryType.LENT, 1200.0, "Card", "SBI"),       // their shoes, on your card
            e(EntryType.PAID_BACK, 300.0, "Card", "SBI"),   // paying someone back with the card
            e(EntryType.LENT, 999.0, "UPI"),                // not on a card
        )
        assertEquals(2000.0, list.cardDues().first { it.name == "SBI" }.charged, 0.001)
        // and spending doesn't change: lending isn't spending
        assertEquals(500.0, list.filter { it.type == EntryType.SPENT }.sumOf { it.cost() }, 0.001)
    }

    /** Card cashback lands on the card: it lowers what you owe on it, like a refund, and is money in, not spending. */
    @Test fun cashbackOntoTheCardLowersTheDue() {
        val list = listOf(
            e(EntryType.SPENT, 5000.0, "Card", "SBI"),
            e(EntryType.RECEIVED, 1279.0, "Card", "SBI"),  // card cashback
            e(EntryType.RECEIVED, 500.0, "UPI"),           // not onto the card
        )
        val sbi = list.cardDues().first { it.name == "SBI" }
        assertEquals(5000.0, sbi.charged, 0.001); assertEquals(1279.0, sbi.refunded, 0.001); assertEquals(3721.0, sbi.due, 0.001)
    }

    /** A bill paid 60 paise over what was logged is the bank rounding up: nothing missing, nothing owed. */
    @Test fun billRoundedToTheRupee() {
        val list = listOf(e(EntryType.SPENT, 4999.4, "Card", "SBI"), e(EntryType.CARD_BILL, 5000.0, "UPI", "SBI"))
        val sbi = list.cardDues().first { it.name == "SBI" }
        assertEquals(0.0, sbi.notLogged, 0.0); assertEquals(0.0, sbi.due, 0.0)
        // a real gap still shows
        val more = listOf(e(EntryType.SPENT, 4990.0, "Card", "SBI"), e(EntryType.CARD_BILL, 5000.0, "UPI", "SBI")).cardDues().first()
        assertEquals(10.0, more.notLogged, 0.001)
    }
}
