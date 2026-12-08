package com.himalayasoni.ledger.core.scan

import kotlin.math.abs

/**
 * Is this character a ₹ or a 7 (or 2)? Looks at the pixels instead of trusting text recognition.
 *
 * Text recognition often reads the ₹ as a 7 (or 2, 3, %), since it knows Latin script best; other OCR engines
 * have the same trouble. A guess from the text alone can't tell "₹25 read as 725" from a real ₹725, so the
 * app crops the suspect character (text recognition gives each character's box) and asks this.
 *
 * The test: a ₹ has two horizontal bars across its top half (the top stroke and the one under it); a 7 or a 2
 * has one at most. Working on the character's own pixels:
 * 1. Background is the most common shade along the border; ink is anything clearly different (light text on a
 *    dark screen works the same).
 * 2. Trim to the ink, then in the top 55% count bands of rows where ink spans at least 55% of the width.
 * 3. Two or more bands: a ₹.
 * Checked against 44 crops (spec/glyphs.json): Inter, Roboto, Poppins, Fira Sans and DejaVu at two sizes, light
 * and dark, and glyphs cut from a real Paytm screenshot. Test: GlyphTestTest.
 */
object GlyphTest {
    /** [gray] is the crop's luminance, 0–255, row by row ([width] × [height]). Null when there's no ink to judge. */
    fun isRupee(gray: IntArray, width: Int, height: Int): Boolean? = topBars(gray, width, height)?.let { it >= 2 }

    internal fun topBars(gray: IntArray, width: Int, height: Int): Int? {
        if (width < 3 || height < 3 || gray.size < width * height) return null
        val border = buildList {
            for (x in 0 until width) { add(gray[x]); add(gray[(height - 1) * width + x]) }
            for (y in 0 until height) { add(gray[y * width]); add(gray[y * width + width - 1]) }
        }.sorted()
        val bg = border[border.size / 2]
        val maxFar = gray.maxOf { abs(it - bg) }
        val cut = maxOf(maxFar * 0.5, 30.0)
        fun ink(x: Int, y: Int) = abs(gray[y * width + x] - bg) > cut
        var top = height; var bottom = -1; var left = width; var right = -1
        for (y in 0 until height) for (x in 0 until width) if (ink(x, y)) {
            if (y < top) top = y; if (y > bottom) bottom = y; if (x < left) left = x; if (x > right) right = x
        }
        if (bottom < 0) return null
        val w = right - left + 1
        val h = bottom - top + 1
        var bands = 0
        var inBand = false
        for (y in top until top + (h * 0.55).toInt()) {
            val share = (left..right).count { ink(it, y) }.toDouble() / w
            if (share >= 0.55) { if (!inBand) bands++; inBand = true } else inBand = false
        }
        return bands
    }
}
