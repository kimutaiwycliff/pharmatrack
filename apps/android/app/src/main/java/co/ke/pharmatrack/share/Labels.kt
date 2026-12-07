package co.ke.pharmatrack.share

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.barcode.Code128
import java.io.File

/**
 * Barcode labels, as the web's LabelPDF: one label per page at the pharmacy's
 * label size (Settings → label size) for a label printer, or a grid on A4 for
 * an ordinary printer. Printed through Android's print system (which lists
 * label printers whose print service is installed) or shared as a PDF.
 */
object Labels {
    data class Item(val code: String, val name: String, val priceCents: Long?, val copies: Int = 1)

    private const val MM = 2.8346f
    private const val MAX_MODULE = 1.6f

    fun sizeOf(labelSize: String): Pair<Int, Int> = if (labelSize == "50x30mm") (50 * MM).toInt() to (30 * MM).toInt() else (40 * MM).toInt() to (30 * MM).toInt()

    private fun text(size: Float, bold: Boolean = false, mono: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; color = android.graphics.Color.BLACK; textAlign = Paint.Align.CENTER
        typeface = when { mono -> Typeface.MONOSPACE; bold -> Typeface.DEFAULT_BOLD; else -> Typeface.DEFAULT }
    }

    private fun fit(p: Paint, s: String, max: Float): String {
        if (p.measureText(s) <= max) return s
        var t = s
        while (t.length > 1 && p.measureText("$t…") > max) t = t.dropLast(1)
        return "$t…"
    }

    /** Draws one label centred in the box (cx = centre, top, width). */
    private fun draw(canvas: android.graphics.Canvas, item: Item, cx: Float, top: Float, width: Float, barHeight: Float, showPrice: Boolean) {
        val name = text(7f, bold = true); val mono = text(7f, mono = true); val small = text(7f)
        var y = top - name.ascent()
        canvas.drawText(fit(name, item.name, width), cx, y, name)
        y += name.descent() + 2f
        val widths = Code128.encode(item.code)
        val total = widths.sum()
        val module = minOf(MAX_MODULE, width / total)
        val left = cx - total * module / 2
        val bar = Paint().apply { color = android.graphics.Color.BLACK }
        Code128.bars(widths, module).forEach { canvas.drawRect(left + it.x, y, left + it.x + it.width, y + barHeight, bar) }
        y += barHeight + 1f - mono.ascent()
        canvas.drawText(item.code, cx, y, mono)
        if (showPrice && item.priceCents != null) { y += mono.descent() + 2f - small.ascent(); canvas.drawText("KES " + Money.fromCents(item.priceCents), cx, y, small) }
    }

    /** sheet = A4 grid; otherwise one label per page at [labelSize]. */
    fun pdf(context: Context, items: List<Item>, sheet: Boolean, labelSize: String): File {
        val doc = PdfDocument()
        val copies = items.flatMap { i -> List(i.copies.coerceAtLeast(1)) { i } }
        if (!sheet) {
            val (w, h) = sizeOf(labelSize)
            copies.forEachIndexed { n, item ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n + 1).create())
                // Name, bars, code and price take ~70pt; centre them on the label.
                draw(page.canvas, item, w / 2f, (h - 70f).coerceAtLeast(4f) / 2f, w - 12f, 34f, true)
                doc.finishPage(page)
            }
        } else {
            val cellW = 130f; val cellH = 90f; val gap = 8f; val pad = 18f
            val cols = ((595 - 2 * pad + gap) / (cellW + gap)).toInt(); val rows = ((842 - 2 * pad + gap) / (cellH + gap)).toInt()
            val dash = Paint().apply { color = android.graphics.Color.GRAY; style = Paint.Style.STROKE; strokeWidth = 0.5f; pathEffect = android.graphics.DashPathEffect(floatArrayOf(3f, 3f), 0f) }
            copies.chunked(cols * rows).forEachIndexed { n, pageItems ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, n + 1).create())
                pageItems.forEachIndexed { i, item ->
                    val x = pad + (i % cols) * (cellW + gap); val y = pad + (i / cols) * (cellH + gap)
                    page.canvas.drawRect(x, y, x + cellW, y + cellH, dash)
                    draw(page.canvas, item, x + cellW / 2, y + 14f, 110f, 28f, true)
                }
                doc.finishPage(page)
            }
        }
        val f = File(Share.dir(context), "barcode-labels-${if (sheet) "sheet" else "single"}-${System.currentTimeMillis()}.pdf")
        f.outputStream().use(doc::writeTo); doc.close()
        return f
    }

    fun share(context: Context, file: File) = Share.send(context, file, "application/pdf", "Barcode labels")

    /** Android's print dialog for the PDF (needs an Activity context). */
    fun print(context: Context, file: File, sheet: Boolean, labelSize: String) {
        val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val media = if (sheet) PrintAttributes.MediaSize.ISO_A4 else {
            val (w, h) = if (labelSize == "50x30mm") 50 to 30 else 40 to 30
            PrintAttributes.MediaSize("pt_label_$labelSize", "Label $labelSize", (w * 1000 / 25.4).toInt(), (h * 1000 / 25.4).toInt()).asLandscape()
        }
        pm.print("PharmaTrack labels", object : PrintDocumentAdapter() {
            override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal?, cb: LayoutResultCallback, extras: Bundle?) {
                if (cancel?.isCanceled == true) { cb.onLayoutCancelled(); return }
                cb.onLayoutFinished(PrintDocumentInfo.Builder(file.name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), old != new)
            }
            override fun onWrite(pages: Array<out PageRange>?, dest: ParcelFileDescriptor, cancel: CancellationSignal?, cb: WriteResultCallback) {
                try {
                    file.inputStream().use { input -> ParcelFileDescriptor.AutoCloseOutputStream(dest).use { input.copyTo(it) } }
                    cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) { cb.onWriteFailed(e.message) }
            }
        }, PrintAttributes.Builder().setMediaSize(media).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build())
    }
}
