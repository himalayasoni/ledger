package com.himalayasoni.ledger.ui.scan

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.himalayasoni.ledger.core.scan.OcrLine
import com.himalayasoni.ledger.core.scan.PaymentScreen
import com.himalayasoni.ledger.core.scan.ScannedPayment
import com.himalayasoni.ledger.core.statement.StatementScan
import com.himalayasoni.ledger.core.statement.StatementReader
import com.himalayasoni.ledger.core.statement.HistoryReader
import kotlinx.coroutines.tasks.await
import java.time.LocalDate

/**
 * Turns shared screenshots into a [ScannedPayment], a list of payments, or orders with their items.
 *
 * Two steps, kept apart on purpose:
 * 1. ML Kit text recognition (on the phone, through Play services; the image never leaves it) gives lines
 *    of text with their positions. We keep each line's height, since the amount is the biggest text.
 * 2. core's [PaymentScreen] rules turn those lines into amount, who, date and UPI reference. That part is
 *    plain Kotlin, so it's unit-tested without a phone (PaymentScreenTest).
 */
object ScreenshotReader {
    sealed interface Result {
        data class Read(val payment: ScannedPayment) : Result
        /** A list of payments: a card statement or a payment app's history (see core's statement package). */
        data class Statement(val scan: StatementScan) : Result
        /** One or more shopping or food orders, with their items (see core's OrderReader). */
        data class Orders(val orders: List<com.himalayasoni.ledger.core.order.ReadOrder>) : Result
        /** Text was found but no amount: probably not a payment screen. */
        data object NotAPayment : Result
        /** The image couldn't be opened, or text recognition isn't ready (first run with no internet). */
        data object Unreadable : Result
    }

    suspend fun read(context: Context, uri: Uri, today: LocalDate = LocalDate.now()): Result = read(context, listOf(uri), today)

    /**
     * One or more images: a single payment's done screen, or a list of payments (several screenshots of it,
     * or one long scroll capture). A list wins when three or more rows are found, or any when several images
     * were shared; otherwise it's read as one payment.
     */
    suspend fun read(context: Context, uris: List<Uri>, today: LocalDate = LocalDate.now()): Result {
        val bitmaps = uris.mapNotNull { uri -> runCatching { context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull() }
        // Samsung names screenshots after the app on screen; most order pages don't say which app they are
        val app = uris.map { com.himalayasoni.ledger.core.order.OrderReader.appOfFile(fileName(context, it)) }
            .filter { it.isNotBlank() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
        return try { read(bitmaps, uris.size, today, app) } finally { bitmaps.forEach { it.recycle() } }
    }

    /** A shared file's name, as the sharing app gives it ("Screenshot_20261216_083719_Zepto.jpg"). */
    private fun fileName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    /** The same, from images already in memory (screenshots, or a PDF's pages drawn as images). [count]: how many were shared. */
    suspend fun read(bitmaps: List<android.graphics.Bitmap>, count: Int = bitmaps.size, today: LocalDate = LocalDate.now(), app: String = ""): Result {
        val pieces = bitmaps.flatMap { pieces(it) ?: emptyList() }
        if (pieces.isEmpty()) return Result.Unreadable
        // an order page checks itself against its bill, so when one reads as an order, it is one
        com.himalayasoni.ledger.core.order.OrderReader.readAll(pieces, today, app).takeIf { it.isNotEmpty() }?.let { return Result.Orders(it) }
        // each piece (an image, or a slice of a tall one) is read both ways; the reading with more rows wins
        val card = StatementScan.merge(pieces.map { StatementReader.read(it) })
        val upi = StatementScan.merge(pieces.map { HistoryReader.read(it, today) })
        val list = if (upi.rows.size > card.rows.size) upi else card
        if (list.rows.size >= 3 || (count > 1 && list.rows.isNotEmpty())) return Result.Statement(list)
        PaymentScreen.read(pieces.first(), today)?.let { return Result.Read(it) }
        return if (list.rows.isNotEmpty()) Result.Statement(list) else Result.NotAPayment
    }

    /**
     * The image's lines of text, with positions. A tall image (a scroll capture) is read in overlapping slices,
     * since text recognition shrinks big images and small print gets lost; each slice comes back on its own,
     * and the overlap is sorted out by StatementScan.merge.
     */
    private suspend fun pieces(bitmap: android.graphics.Bitmap): List<List<OcrLine>>? = runCatching {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val w = bitmap.width; val h = bitmap.height
            if (h <= w * 5 / 2) return@runCatching listOf(recognise(recognizer, bitmap, 0))
            val slice = w * 2; val overlap = w / 4
            val out = mutableListOf<List<OcrLine>>()
            var y = 0
            while (y < h) {
                val sh = minOf(slice, h - y)
                val part = android.graphics.Bitmap.createBitmap(bitmap, 0, y, w, sh)
                out += recognise(recognizer, part, y)
                part.recycle()
                if (y + sh >= h) break
                y += slice - overlap
            }
            out
        } finally { recognizer.close() }
    }.getOrNull()

    /** Text recognition on one image (or slice, [dy] pixels down the whole), with each ₹-or-digit checked against the pixels. */
    private suspend fun recognise(recognizer: com.google.mlkit.vision.text.TextRecognizer, bitmap: android.graphics.Bitmap, dy: Int): List<OcrLine> =
        recognizer.process(InputImage.fromBitmap(bitmap, 0)).await().textBlocks.flatMap { it.lines }.map { l ->
            val b = l.boundingBox
            val (text, checked) = checkRupees(l, bitmap)
            OcrLine(text, b?.height() ?: 0, b?.left ?: 0, (b?.top ?: 0) + dy, digitsChecked = checked, width = b?.width() ?: 0)
        }.sortedBy { it.top }

    private val suspect = Regex("""^[-+–−]?[72][0-9,]*(\.[0-9]{1,2})?$""")

    /**
     * Text recognition reads a ₹ as a 7 or 2 more often than not. For every number in the line that starts with a 7
     * or 2, crop that first character from the image and ask core's GlyphTest whether it's really a ₹ (two bars
     * across its top). A ₹ is put back in the text; either way the line is marked checked, so the readers trust it.
     * No character boxes (an older Play services): the line is left as read, and the readers treat it as a guess.
     */
    private fun checkRupees(line: com.google.mlkit.vision.text.Text.Line, bitmap: android.graphics.Bitmap): Pair<String, Boolean> {
        var checked = false
        var changed = false
        val words = line.elements.map { e ->
            if (!suspect.matches(e.text)) return@map e.text
            val digit = e.symbols.firstOrNull { it.text.firstOrNull()?.isDigit() == true } ?: return@map e.text
            val box = digit.boundingBox ?: return@map e.text
            val rupee = isRupee(bitmap, box) ?: return@map e.text
            checked = true
            if (!rupee) return@map e.text
            changed = true
            val at = e.text.indexOfFirst { it.isDigit() }
            e.text.substring(0, at) + "₹" + e.text.substring(at + 1)
        }
        return (if (changed) words.joinToString(" ") else line.text) to checked
    }

    private fun isRupee(bitmap: android.graphics.Bitmap, box: android.graphics.Rect): Boolean? {
        val pad = 2
        val r = android.graphics.Rect(box.left - pad, box.top - pad, box.right + pad, box.bottom + pad)
        if (!r.intersect(0, 0, bitmap.width, bitmap.height) || r.width() < 4 || r.height() < 6) return null
        val px = IntArray(r.width() * r.height())
        bitmap.getPixels(px, 0, r.width(), r.left, r.top, r.width(), r.height())
        val gray = IntArray(px.size) { i ->
            val c = px[i]
            (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
        return com.himalayasoni.ledger.core.scan.GlyphTest.isRupee(gray, r.width(), r.height())
    }
}
