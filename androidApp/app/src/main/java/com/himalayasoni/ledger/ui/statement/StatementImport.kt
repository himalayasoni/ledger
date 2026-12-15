package com.himalayasoni.ledger.ui.statement

import android.content.Context
import com.himalayasoni.ledger.ui.add.AddRequest
import com.himalayasoni.ledger.ui.scan.PdfStatement
import com.himalayasoni.ledger.ui.scan.ScreenshotReader
import java.io.File

/** Opening a statement PDF, shared by the quick add pop-up (first try) and the password page (after you type one). */
object StatementImport {
    /**
     * Try [password], or else each password you asked Ledger to remember, or none. A list goes to the review page
     * (PendingImport.start); a locked PDF to the password page (PendingImport.lock). Returns a message for the
     * pop-up when there's nothing to review, null when the app should open.
     */
    suspend fun open(context: Context, file: File, password: String?, remember: Boolean = false): AddRequest.Scan? {
        val tries = if (password != null) listOf(password) else listOf<String?>(null) + PdfStatement.remembered(context)
        var last: PdfStatement.Opened = PdfStatement.Opened.Unreadable
        for (p in tries) {
            last = PdfStatement.open(file, p)
            if (last is PdfStatement.Opened.Read) { if (remember && p != null) PdfStatement.remember(context, p); break }
        }
        return when (val r = last) {
            is PdfStatement.Opened.Read -> when (val res = r.result) {
                is ScreenshotReader.Result.Statement -> { PendingImport.start(res.scan); file.delete(); null }
                // a receipt PDF with items (Zomato's, say)
                is ScreenshotReader.Result.Orders -> { PendingImport.clear(); com.himalayasoni.ledger.ui.order.PendingOrders.start(res.orders); file.delete(); null }
                else -> { PendingImport.clear(); file.delete(); AddRequest.Scan.NotAPayment }
            }
            PdfStatement.Opened.NeedsPassword -> { PendingImport.lock(file); null }
            PdfStatement.Opened.WrongPassword ->
                if (password == null) { PendingImport.lock(file); null }
                else { PendingImport.updateLocked { it.copy(wrong = true, busy = false) }; null }
            PdfStatement.Opened.TooOld -> {
                PendingImport.lock(file)
                PendingImport.updateLocked { it.copy(problem = "This PDF is locked, and Android only lets apps open locked PDFs from Android 15. Take screenshots of it instead.") }
                null
            }
            PdfStatement.Opened.Unreadable -> { file.delete(); AddRequest.Scan.Unreadable }
        }
    }
}
