package com.himalayasoni.ledger.ui.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A statement PDF (the one the bank emails every month), shared or opened with Ledger.
 *
 * Each page is drawn as an image with Android's own PDF renderer and read by the same reader as screenshots
 * ([ScreenshotReader]): the table rows come back the same way, and the ₹ check applies the same way. Drawn from
 * the PDF itself, the text is crisp, so it reads far better than a photo.
 *
 * Bank PDFs are usually locked with a password. Android lets an app open those from Android 15 (API 35, the
 * LoadParams password); before that a locked PDF can't be opened at all, and Ledger says so.
 * Passwords you choose to remember are kept on this phone only (app-private settings), never synced.
 */
object PdfStatement {
    sealed interface Opened {
        data class Read(val result: ScreenshotReader.Result) : Opened
        data object NeedsPassword : Opened
        data object WrongPassword : Opened
        data object TooOld : Opened       // locked, and this Android can't open locked PDFs
        data object Unreadable : Opened
    }

    /** Copy what was shared into Ledger's cache: the sharing app's permission to read it only lasts a moment. */
    fun copyIn(context: Context, uri: Uri): File? = runCatching {
        val f = File(context.cacheDir, "statement.pdf")
        context.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: return null
        f
    }.getOrNull()

    suspend fun open(file: File, password: String?): Opened = withContext(Dispatchers.IO) {
        val fd = runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()
            ?: return@withContext Opened.Unreadable
        val renderer = try {
            if (password != null && Build.VERSION.SDK_INT >= 35)
                PdfRenderer(fd, android.graphics.pdf.LoadParams.Builder().setPassword(password).build())
            else PdfRenderer(fd)
        } catch (e: SecurityException) {
            fd.close()
            return@withContext when {
                Build.VERSION.SDK_INT < 35 -> Opened.TooOld
                password == null -> Opened.NeedsPassword
                else -> Opened.WrongPassword
            }
        } catch (e: Exception) { fd.close(); return@withContext Opened.Unreadable }
        val pages = renderer.use { r -> (0 until minOf(r.pageCount, 12)).map { i -> r.openPage(i).use { draw(it) } } }
        try { Opened.Read(ScreenshotReader.read(pages, count = pages.size)) } finally { pages.forEach { it.recycle() } }
    }

    /** A page as an image about 1600 pixels wide, on white (a PDF page is see-through where nothing is printed). */
    private fun draw(page: PdfRenderer.Page): Bitmap {
        val scale = 1600f / page.width
        val bmp = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        page.render(bmp, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bmp
    }

    // passwords you asked Ledger to remember: tried by themselves before asking
    private fun prefs(c: Context) = c.getSharedPreferences("ledger", Context.MODE_PRIVATE)
    fun remembered(c: Context): List<String> = prefs(c).getStringSet("pdfPasswords", emptySet()).orEmpty().toList()
    fun remember(c: Context, password: String) =
        prefs(c).edit().putStringSet("pdfPasswords", (remembered(c) + password).toSet()).apply()
}
