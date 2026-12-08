package com.himalayasoni.ledger.core.scan

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Every crop in spec/glyphs.json, ₹ or not, judged the right way. */
class GlyphTestTest {
    @Test fun tellsRupeeFromSevenAndTwo() {
        val file = listOf("../../spec/glyphs.json", "spec/glyphs.json").map(::File).first { it.exists() }
        val cases = JsonParser.parseString(file.readText()).asJsonObject.getAsJsonArray("cases")
        var checked = 0
        for (c in cases) {
            val o = c.asJsonObject
            val w = o["w"].asInt; val h = o["h"].asInt; val hex = o["gray"].asString
            val gray = IntArray(w * h) { hex.substring(it * 2, it * 2 + 2).toInt(16) }
            assertEquals(o["source"].asString + " " + o["label"].asString, o["label"].asString == "rupee", GlyphTest.isRupee(gray, w, h))
            checked++
        }
        assertEquals(44, checked)
    }

    @Test fun blankIsNoAnswer() = assertNull(GlyphTest.isRupee(IntArray(100) { 255 }, 10, 10))
}
