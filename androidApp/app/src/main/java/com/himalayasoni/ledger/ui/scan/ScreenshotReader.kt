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
 * Turns a shared screenshot into a [ScannedPayment].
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
        val pieces = uris.flatMap { lines(context, it) ?: emptyList() }
        if (pieces.isEmpty()) return Result.Unreadable
        // each piece (an image, or a slice of a tall one) is read both ways; the reading with more rows wins
        val card = StatementScan.merge(pieces.map { StatementReader.read(it) })
        val upi = StatementScan.merge(pieces.map { HistoryReader.read(it, today) })
        val list = if (upi.rows.size > card.rows.size) upi else card
        if (list.rows.size >= 3 || (uris.size > 1 && list.rows.isNotEmpty())) return Result.Statement(list)
        PaymentScreen.read(pieces.first(), today)?.let { return Result.Read(it) }
        return if (list.rows.isNotEmpty()) Result.Statement(list) else Result.NotAPayment
    }

    /**
     * The image's lines of text, with positions. A tall image (a scroll capture) is read in overlapping slices,
     * since text recognition shrinks big images and small print gets lost; each slice comes back on its own,
     * and the overlap is sorted out by StatementScan.merge.
     */
    private suspend fun lines(context: Context, uri: Uri): List<List<OcrLine>>? = runCatching {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            suspend fun recognise(image: InputImage, dy: Int = 0) = recognizer.process(image).await().textBlocks.flatMap { it.lines }
                .map { l -> val b = l.boundingBox; OcrLine(l.text, b?.height() ?: 0, b?.left ?: 0, (b?.top ?: 0) + dy) }
                .sortedBy { it.top }
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth; val h = bounds.outHeight
            if (w <= 0 || h <= w * 5 / 2) return@runCatching listOf(recognise(InputImage.fromFilePath(context, uri)))
            val bitmap = context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) } ?: return@runCatching null
            val slice = w * 2; val overlap = w / 4
            val out = mutableListOf<List<OcrLine>>()
            var y = 0
            while (y < h) {
                val sh = minOf(slice, h - y)
                val part = android.graphics.Bitmap.createBitmap(bitmap, 0, y, w, sh)
                out += recognise(InputImage.fromBitmap(part, 0), y)
                part.recycle()
                if (y + sh >= h) break
                y += slice - overlap
            }
            bitmap.recycle()
            out
        } finally { recognizer.close() }
    }.getOrNull()
}
