package com.himalayasoni.ledger.core.order

import com.himalayasoni.ledger.core.domain.Filters
import com.himalayasoni.ledger.core.domain.costByCategory
import com.himalayasoni.ledger.core.domain.itemsFor
import com.himalayasoni.ledger.core.domain.search
import com.himalayasoni.ledger.core.model.Charge
import com.himalayasoni.ledger.core.model.Entry
import com.himalayasoni.ledger.core.model.EntryType
import com.himalayasoni.ledger.core.model.Item
import com.himalayasoni.ledger.core.model.Order
import com.himalayasoni.ledger.core.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OrdersTest {
    private val today = LocalDate.of(2026, 12, 15)
    private fun spend(id: String, amount: Double, date: LocalDate = today, cat: String = "Groceries", desc: String = "Blinkit", order: Order? = null, type: EntryType = EntryType.SPENT) =
        Entry(id, type, amount, date, description = desc, category = cat, order = order, createdAt = 1, updatedAt = 1)

    private val blinkit = Order("Blinkit", "ORD48344065047", listOf(
        Item("Uncle Chipps Spicy Treat Potato Chips", 20.0), Item("Lay's India's Magic Masala Potato Chips", 32.0, mrp = 35.0),
        Item("Classic Connect", 428.0), Item("Organic Mud Hookah Chillum by Smokey Lust", 75.0), Item("Pre-Cut Hookah Foil by Cocoyaya", 100.0),
    ), listOf(Charge("Convenience charge", 18.0), Charge("Delivery charges", 12.0)))

    private fun Order.cats(vararg c: String) = copy(items = items.mapIndexed { i, it -> it.copy(category = c[i]) })

    @Test fun oneCategoryForEverythingIsThePayments() {
        val e = spend("a", 685.0).withOrder(blinkit.cats("Munchies", "Munchies", "Munchies", "Munchies", "Munchies"), 2)
        assertEquals("Munchies", e.category)
        assertTrue(e.parts.isEmpty())
        assertTrue(e.order!!.items.all { it.category.isEmpty() })
    }

    @Test fun twoCategoriesSplitThePaymentWithFeesSharedOut() {
        val e = spend("a", 685.0).withOrder(blinkit.cats("Munchies", "Munchies", "Cigarettes", "Cigarettes", "Cigarettes"), 2)
        assertEquals(listOf(Part(630.62, "Cigarettes"), Part(54.38, "Munchies")), e.parts.sortedByDescending { it.amount })
        assertEquals(685.0, e.parts.sumOf { it.amount }, 0.0001)
        assertEquals("Cigarettes", e.category)
        assertEquals(54.38, e.costByCategory().toMap()["Munchies"]!!, 0.001)
    }

    @Test fun itemsWithoutCategoriesFollowThePayment() {
        val e = spend("a", 685.0, cat = "Shopping").withOrder(blinkit.cats("", "", "Cigarettes", "Cigarettes", "Cigarettes"), 2)
        assertEquals(setOf("Cigarettes", "Shopping"), e.parts.map { it.category }.toSet())
        // changing one item later
        val all = e.withItemCategory(0, "Cigarettes", 3).withItemCategory(1, "Cigarettes", 3)
        assertEquals("Cigarettes", all.category)
        assertTrue(all.parts.isEmpty())
    }

    @Test fun findsThePaymentAlreadyLogged() {
        val read = ReadOrder(items = blinkit.items, itemTotal = 655.0, paid = 685.0, id = "ORD1")
        val entries = listOf(
            spend("same", 685.0, today.minusDays(3)),
            spend("rounded", 684.6, today.minusDays(1)),               // within a rupee
            spend("off", 690.0),                                         // not the amount
            spend("old", 685.0, today.minusDays(70)),                    // too long ago
            spend("in", 685.0, type = EntryType.RECEIVED),               // money in
            spend("other", 685.0, order = blinkit.copy(id = "X")),       // already has another order
        )
        assertEquals(listOf("rounded", "same"), entries.paymentsFor(read, today).map { it.id })
        // with the page's date, only that date (statements post a few days late)
        assertEquals(listOf("same"), entries.paymentsFor(read.copy(date = today.minusDays(5)), today).map { it.id })
        // the same order again is offered first, so adding it twice updates it
        val again = entries + spend("this", 685.0, today.minusDays(10), order = blinkit.copy(id = "ORD1"))
        assertEquals("this", again.paymentsFor(read, today).first().id)
        assertEquals("this", again.withOrderId("ORD1")!!.id)
        assertNull(again.withOrderId(""))
    }

    @Test fun remembersWhatEachThingIs() {
        val past = listOf(spend("a", 685.0).withOrder(blinkit.cats("Munchies", "Munchies", "Cigarettes", "Cigarettes", "Cigarettes"), 5))
        val m = ItemMemory(past)
        assertEquals(ItemMemory.Guess("Cigarettes", true), m.lookup("CLASSIC CONNECT"))
        // a brand seen in one category is a guess for its other products
        assertEquals(ItemMemory.Guess("Munchies", false), m.lookup("Lay's Classic Salted"))
        assertNull(m.lookup("Amul Taaza Milk"))
        // a brand in two categories is no guess
        val mixed = past + spend("b", 50.0).withOrder(Order(items = listOf(Item("Classic Milds", 30.0, category = "Gifts"), Item("Kurkure", 20.0, category = "Munchies"))), 6)
        assertNull(ItemMemory(mixed).lookup("Classic Ice Burst"))
    }

    @Test fun searchFindsWhatYouBought() {
        val e = spend("a", 685.0).withOrder(blinkit, 2)
        val found = listOf(e, spend("b", 100.0, desc = "Zepto")).search(Filters(query = "hookah"), today)
        assertEquals(listOf("a"), found.map { it.id })
        assertEquals(listOf("Organic Mud Hookah Chillum by Smokey Lust", "Pre-Cut Hookah Foil by Cocoyaya"), e.itemsFor("hookah").map { it.name })
        // a search about the payment itself doesn't single out items
        assertTrue(e.itemsFor("blinkit").isEmpty())
    }
}
