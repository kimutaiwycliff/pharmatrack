package co.ke.pharmatrack.share

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import co.ke.pharmatrack.domain.Csv
import co.ke.pharmatrack.domain.printing.Paper
import co.ke.pharmatrack.domain.printing.ReceiptDoc
import co.ke.pharmatrack.domain.printing.Receipts
import java.io.File

/**
 * Files for the share sheet (Files, Drive, email, WhatsApp…), as 1.x does:
 * written to cache/shared and handed over through the FileProvider.
 */
object Share {
    private fun dir(context: Context) = File(context.cacheDir, "shared").apply { mkdirs() }

    private fun send(context: Context, file: File, mime: String, title: String) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val intent = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun csv(context: Context, fileName: String, headers: List<String>, rows: List<List<Any?>>) {
        val f = File(dir(context), fileName).apply { writeText(Csv.of(headers, rows)) }
        send(context, f, "text/csv", fileName)
    }

    /**
     * The receipt as a receipt-width PDF (227 pt ≈ 80 mm, like 1.x), drawn from
     * the same lines the printer prints, so what's shared matches what's printed.
     */
    fun receiptPdf(context: Context, doc: ReceiptDoc, paper: Paper) {
        val lines = Receipts.preview(doc, paper)
        val width = 227; val margin = 8f
        val cols = lines.maxOfOrNull { it.length }?.coerceAtLeast(24) ?: 32
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; color = android.graphics.Color.BLACK }
        // Largest size at which the longest line fits the page.
        paint.textSize = 10f
        paint.textSize = (10f * (width - 2 * margin) / paint.measureText("M".repeat(cols))).coerceAtMost(10f)
        val lineH = paint.fontSpacing
        val height = (2 * margin + lineH * lines.size).toInt() + 4
        val pdf = PdfDocument()
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(width, height, 1).create())
        var y = margin - paint.ascent()
        for (l in lines) { page.canvas.drawText(l, margin, y, paint); y += lineH }
        pdf.finishPage(page)
        val name = "receipt-${doc.receiptNumber.ifEmpty { "sale" }.replace(Regex("[^A-Za-z0-9-]"), "_")}.pdf"
        val f = File(dir(context), name)
        f.outputStream().use(pdf::writeTo)
        pdf.close()
        send(context, f, "application/pdf", "Receipt ${doc.receiptNumber}")
    }
}
