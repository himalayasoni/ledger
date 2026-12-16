package com.himalayasoni.ledger.core.order

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.himalayasoni.ledger.core.scan.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Every order page in spec/orders.json (real screenshots from seven apps) read into the right items and bill. */
class OrderReaderTest {
    private val doc = JsonParser.parseString(listOf("../../spec/orders.json", "spec/orders.json").map(::File).first { it.exists() }.readText()).asJsonObject
    private val today = LocalDate.parse(doc["today"].asString)

    private fun lines(img: com.google.gson.JsonArray) = img.map { l ->
        val a = l.asJsonArray
        OcrLine(a[0].asString, a[1].asInt, a[2].asInt, a[3].asInt, digitsChecked = a[5].asBoolean, width = a[4].asInt)
    }

    @Test fun readsEveryApp() {
        val cases = doc.getAsJsonArray("cases")
        for (c in cases) check(c.asJsonObject)
        assertEquals(11, cases.size())
    }

    /**
     * Text recognition's boxes aren't the same from phone to phone: taller or shorter, a few pixels up or down.
     * The same pages, with every box resized and nudged, must read the same.
     */
    @Test fun boxSizesDontMatter() {
        val rnd = java.util.Random(7)
        for (scale in listOf(0.85, 1.0, 1.2, 1.35)) for (round in 0 until 5) for (c in doc.getAsJsonArray("cases")) {
            check(c.asJsonObject) { l ->
                val h = (l.height * scale).toInt()
                l.copy(height = h, top = l.top - (h - l.height) / 2 + rnd.nextInt(9) - 4, left = l.left + rnd.nextInt(7) - 3)
            }
        }
    }

    private fun check(c: JsonObject, change: (OcrLine) -> OcrLine = { it }) {
        val name = c["name"].asString
        val images = c.getAsJsonArray("images").map { lines(it.asJsonArray).map(change) }
        val orders = OrderReader.readAll(images, today)
        assertEquals("$name: one order", 1, orders.size)
        val o = orders.single()
        val e = c.getAsJsonObject("expect")
        fun num(k: String) = e[k]?.takeIf { !it.isJsonNull }?.asDouble
        val items = e.getAsJsonArray("items").map { it.asJsonObject }
        assertEquals("$name: items\n${o.items.joinToString("\n")}", items.size, o.items.size)
        items.forEachIndexed { i, x ->
            val got = o.items[i]
            assertEquals("$name item $i", x["name"].asString, got.name)
            assertEquals("$name item $i amount", x["amount"].asDouble, got.amount, 0.001)
            assertEquals("$name item $i qty", x["qty"].asInt, got.qty)
            assertEquals("$name item $i size", x["size"].asString, got.size)
            assertEquals("$name item $i mrp", x["mrp"].asDouble, got.mrp, 0.001)
            assertEquals("$name item $i cut", x["cut"].asBoolean, got.cut)
        }
        val charges = e.getAsJsonArray("charges").map { it.asJsonArray }
        assertEquals("$name: charges ${o.charges}", charges.map { it[0].asString to it[1].asDouble }, o.charges.map { it.label to it.amount })
        assertEquals("$name: item total", num("itemTotal"), o.itemTotal)
        assertEquals("$name: paid", num("paid"), o.paid)
        assertEquals("$name: adds up", e["addsUp"].asBoolean, o.addsUp)
        assertEquals("$name: app", e["app"].asString, o.app)
        assertEquals("$name: id", e["id"].asString, o.id)
        assertEquals("$name: date", e["date"]?.takeIf { !it.isJsonNull }?.asString, o.date?.toString())
        e["paidWith"]?.let { assertEquals("$name: paid with", it.asString, o.paidWith) }
        assertEquals("$name: unsure", e["unsure"]?.asJsonArray?.map { it.asInt }?.toSet() ?: emptySet<Int>(), o.unsure)
    }

    /** Samsung names a screenshot after the app on screen, which order pages themselves mostly don't. */
    @Test fun appFromTheScreenshotsName() {
        assertEquals("Zepto", OrderReader.appOfFile("Screenshot_20261216_083719_Zepto.jpg"))
        assertEquals("Blinkit", OrderReader.appOfFile("Screenshot_20261215_185958_Blinkit.png"))
        assertEquals("Amazon", OrderReader.appOfFile("Screenshot_20261215_190012_Amazon Shopping.jpg"))
        assertEquals("", OrderReader.appOfFile("Screenshot_20261215-190012.png"))   // a Pixel: no app in the name
        assertEquals("", OrderReader.appOfFile("1000188722.jpg"))
        // the page's own word wins: Instamart inside the Swiggy app
        val instamart = doc.getAsJsonArray("cases").map { it.asJsonObject }.first { it["name"].asString.startsWith("Swiggy Instamart") }
        val read = OrderReader.readAll(instamart.getAsJsonArray("images").map { lines(it.asJsonArray) }, today, app = "Swiggy").single()
        assertEquals("Swiggy Instamart", read.app)
        val zepto = doc.getAsJsonArray("cases").map { it.asJsonObject }.first { it["name"].asString.startsWith("Zepto, an order in two") }
        assertEquals("Zepto", OrderReader.readAll(zepto.getAsJsonArray("images").map { lines(it.asJsonArray) }, today, app = "Zepto").single().app)
    }

    /** A Paytm history screen or a payment receipt has prices but isn't an order. */
    @Test fun aPaymentListIsNotAnOrder() {
        val lines = listOf(
            OcrLine("Paid to Raseed", 36, 200, 400, width = 300), OcrLine("- ₹313", 36, 900, 400, width = 110),
            OcrLine("Paid to Zepto", 36, 200, 560, width = 280), OcrLine("- ₹292", 36, 900, 560, width = 110),
            OcrLine("Received from Rahul", 36, 200, 720, width = 380), OcrLine("+ ₹500", 36, 900, 720, width = 110),
        )
        assertTrue(OrderReader.readAll(listOf(lines), today).isEmpty())
    }
}
