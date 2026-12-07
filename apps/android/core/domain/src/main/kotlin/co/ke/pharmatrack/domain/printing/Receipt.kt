package co.ke.pharmatrack.domain.printing

import co.ke.pharmatrack.domain.Money
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

/** Receipt model every renderer uses (packages/core/src/printing/receipt.ts). */
data class ReceiptLine(
    val name: String,
    val qtyLabel: String,
    val totalCents: Long,
    val discountCents: Long? = null,
    val unitPriceCents: Long? = null,
)

data class LogoRaster(val width: Int, val height: Int, val data: String)

data class ReceiptDoc(
    val shopName: String,
    val branchName: String? = null,
    val address: String? = null,
    val phone: String? = null,
    val email: String? = null,
    val registration: String? = null,
    val kraPin: String? = null,
    val headerLines: List<String>? = null,
    val receiptNumber: String,
    val dateText: String,
    val cashier: String? = null,
    val customer: String? = null,
    val lines: List<ReceiptLine>,
    val subtotalCents: Long,
    val discountCents: Long,
    val totalCents: Long,
    val paymentLabel: String,
    val paidCents: Long? = null,
    val changeCents: Long? = null,
    /** A credit sale: replaces the "Paid" line (ADR-026). */
    val owedCents: Long? = null,
    val customerPhone: String? = null,
    val mpesaReference: String? = null,
    val footer: String? = null,
    val footerLines: List<String>? = null,
    val qrData: String? = null,
    val qrCaption: String? = null,
    val logoDataUrl: String? = null,
    val logoRaster: LogoRaster? = null,
)

enum class Paper(val key: String, val columns: Int, val dots: Int) {
    MM58("58mm", 32, 384), MM80("80mm", 48, 576);
    companion object { fun of(key: String?) = if (key == "58mm") MM58 else MM80 }
}

data class ReceiptRow(val text: String, val align: Align = Align.Left, val bold: Boolean = false, val big: Boolean = false)

const val DEFAULT_FOOTER = "Thank you - get well soon"

object Receipts {
    fun headerLines(doc: ReceiptDoc): List<String> = listOfNotNull(
        doc.branchName, doc.address, doc.phone?.takeIf { it.isNotEmpty() }?.let { "Tel: $it" }, doc.email, doc.registration,
        doc.kraPin?.takeIf { it.isNotEmpty() }?.let { "KRA PIN: $it" },
    ).plus(doc.headerLines.orEmpty()).filter { it.isNotBlank() }

    fun footerLines(doc: ReceiptDoc): List<String> = doc.footerLines?.filter { it.isNotBlank() } ?: listOf(doc.footer ?: DEFAULT_FOOTER)

    /** "2 x Strip of 10 @ 120.00" (no thousands separator, no KES). */
    fun qtyText(l: ReceiptLine): String = if (l.unitPriceCents != null) "${l.qtyLabel} @ ${plain(l.unitPriceCents)}" else l.qtyLabel

    private fun plain(c: Long): String { val a = kotlin.math.abs(c); return "${if (c < 0) "-" else ""}${a / 100}.${(a % 100).toString().padStart(2, '0')}" }

    private val WS = Regex("\\s+")

    /** Words wrapped to [width]; over-long words are hard-split. */
    fun wrapText(s: String, width: Int): List<String> {
        val words = toPrinterText(s).split(WS).filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        var cur = ""
        for (word in words) {
            var w = word
            while (w.length > width) {
                if (cur.isNotEmpty()) { out += cur; cur = "" }
                out += w.substring(0, width)
                w = w.substring(width)
            }
            when {
                cur.isEmpty() -> cur = w
                cur.length + 1 + w.length <= width -> cur += " $w"
                else -> { out += cur; cur = w }
            }
        }
        if (cur.isNotEmpty()) out += cur
        return out.ifEmpty { listOf("") }
    }

    /** "Label        value"; the label is cut short, never the value. */
    fun pairLine(left: String, right: String, width: Int): String {
        val l = toPrinterText(left)
        val r = toPrinterText(right)
        val room = width - r.length - 1
        if (room < 1) return r.take(width)
        val label = if (l.length > room) l.take(maxOf(0, room - 1)) + "." else l
        return label + " ".repeat(width - label.length - r.length) + r
    }

    fun rows(doc: ReceiptDoc, paper: Paper): List<ReceiptRow> {
        val w = paper.columns
        val half = w / 2
        val rule = ReceiptRow("-".repeat(w))
        val rows = mutableListOf<ReceiptRow>()
        fun center(text: String, bold: Boolean = false, big: Boolean = false) =
            wrapText(text, if (big) half else w).forEach { rows += ReceiptRow(it, Align.Center, bold, big) }
        fun pair(l: String, r: String, bold: Boolean = false) { rows += ReceiptRow(pairLine(l, r, w), bold = bold) }
        val kes = Money::formatKES

        center(doc.shopName.uppercase(java.util.Locale.ROOT), bold = true, big = true)
        headerLines(doc).forEach { center(it) }
        rows += rule
        pair("Receipt", doc.receiptNumber)
        pair("Date", doc.dateText)
        if (!doc.cashier.isNullOrEmpty()) pair("Served by", doc.cashier)
        if (!doc.customer.isNullOrEmpty()) pair("Customer", doc.customer)
        rows += rule
        for (l in doc.lines) {
            wrapText(l.name, w).forEach { rows += ReceiptRow(it, bold = true) }
            val qty = qtyText(l)
            val amount = kes(l.totalCents)
            // 58 mm fix: a long quantity wraps and the amount moves to its own line.
            if (2 + qty.length + 1 + amount.length <= w) pair("  $qty", amount)
            else {
                wrapText(qty, w - 2).forEach { rows += ReceiptRow("  $it") }
                pair("", amount)
            }
            if ((l.discountCents ?: 0) > 0) pair("  Discount", "-${kes(l.discountCents!!)}")
        }
        rows += rule
        if (doc.discountCents > 0) {
            pair("Subtotal", kes(doc.subtotalCents))
            pair("Discount", "-${kes(doc.discountCents)}")
        }
        val total = kes(doc.totalCents)
        if (total.length + 6 <= half) rows += ReceiptRow(pairLine("TOTAL", total, half), bold = true, big = true)
        else pair("TOTAL", total, bold = true)
        if (doc.owedCents != null) {
            pair("ON CREDIT - TO PAY", kes(doc.owedCents), bold = true)
            if (!doc.customerPhone.isNullOrEmpty()) pair("Customer phone", doc.customerPhone)
        } else pair("Paid (${doc.paymentLabel})", kes(doc.paidCents ?: doc.totalCents))
        if ((doc.changeCents ?: 0) > 0) pair("Change", kes(doc.changeCents!!))
        if (!doc.mpesaReference.isNullOrEmpty()) pair("M-Pesa ref", doc.mpesaReference)
        val footer = footerLines(doc)
        if (footer.isNotEmpty()) {
            rows += rule
            footer.forEach { center(it) }
        }
        return rows
    }

    /** The receipt as plain text, as printed (minus styling). */
    fun preview(doc: ReceiptDoc, paper: Paper): List<String> = rows(doc, paper).map { r ->
        val width = if (r.big) paper.columns / 2 else paper.columns
        when (r.align) {
            Align.Center -> " ".repeat(maxOf(0, (width - r.text.length) / 2)) + r.text
            Align.Right -> r.text.padStart(width)
            Align.Left -> r.text
        }
    }

    data class EncodeOptions(val paper: Paper, val openDrawer: Boolean = false, val cut: Boolean = true, val copies: Double = 1.0)

    /** ESC/POS bytes for a receipt, ready for any transport. */
    fun encode(doc: ReceiptDoc, opts: EncodeOptions): ByteArray {
        val p = EscPos().init()
        if (opts.openDrawer) p.openDrawer()
        val copies = jsRound(opts.copies).coerceIn(1, 3).toInt()
        val logo = doc.logoRaster?.takeIf { it.width <= opts.paper.dots }
        val logoBytes = logo?.let { Base64Lenient.decode(it.data) }
        repeat(copies) {
            if (logo != null && logoBytes != null) p.align(Align.Center).raster(logo.width, logo.height, logoBytes).feed(1)
            for (r in rows(doc, opts.paper)) {
                val s = if (r.big) 2.0 else 1.0
                p.align(r.align).bold(r.bold).size(s, s).line(r.text)
            }
            p.size(1.0, 1.0).bold(false)
            if (!doc.qrData.isNullOrEmpty()) {
                val q = qrRaster(doc.qrData, opts.paper.dots, if (opts.paper == Paper.MM58) 4 else 5)
                p.align(Align.Center).raster(q.width, q.height, q.data).line()
                if (!doc.qrCaption.isNullOrEmpty()) wrapText(doc.qrCaption, opts.paper.columns).forEach { p.line(it) }
            }
            p.align(Align.Left).feed(3)
            if (opts.cut) p.cut()
        }
        return p.bytes()
    }

    /** A short self-test page: proves the connection, paper width and cutter. No drawer kick. */
    fun testPage(paper: Paper, printerName: String, shopName: String?, `when`: String): ByteArray {
        val w = paper.columns
        val p = EscPos().init().align(Align.Center).bold(true).size(2.0, 2.0).line("TEST PRINT").size(1.0, 1.0).bold(false)
        p.line(shopName ?: "PharmaTrack").line("-".repeat(w)).align(Align.Left)
        p.line(pairLine("Printer", printerName, w)).line(pairLine("Paper", "${paper.key} ($w chars)", w)).line(pairLine("Time", `when`, w))
        p.line("0123456789".repeat((w + 9) / 10).take(w))
        p.align(Align.Center).line("Centred text and a ruler that").line("fits the paper = all set.").feed(3).cut()
        return p.bytes()
    }

    class Qr(val width: Int, val height: Int, val data: ByteArray)

    /**
     * QR code as a 1-bit raster (generic printers ignore GS ( k). Error level M,
     * smallest version, 2-module quiet zone; padding on the right.
     * Uses ZXing: it scans the same as the TS output (qrcode-generator) but the
     * mask may differ, so fixtures compare size, not bytes.
     */
    fun qrRaster(data: String, maxDots: Int, moduleDots: Int = 5, quiet: Int = 2): Qr {
        val code = // No CHARACTER_SET hint: it adds an ECI segment and can push the code up a version.
        Encoder.encode(data, ErrorCorrectionLevel.M)
        val matrix = code.matrix
        val n = matrix.width
        val cells = n + quiet * 2
        val m = maxOf(1, minOf(moduleDots, maxDots / cells))
        val side = cells * m
        val width = ((side + 7) / 8) * 8
        val rowBytes = width / 8
        val out = ByteArray(rowBytes * side)
        for (r in 0 until n) for (c in 0 until n) {
            if (matrix.get(c, r).toInt() != 1) continue
            val x0 = (c + quiet) * m
            val y0 = (r + quiet) * m
            for (y in y0 until y0 + m) for (x in x0 until x0 + m) {
                val i = y * rowBytes + (x shr 3)
                out[i] = (out[i].toInt() or (0x80 ushr (x and 7))).toByte()
            }
        }
        return Qr(width, side, out)
    }
}

/** Base64 exactly as core's bytesToBase64 / lenient base64ToBytes (bad chars read as 'A'). */
object Base64Lenient {
    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder()
        var i = 0
        while (i < bytes.size) {
            val a = bytes[i].toInt() and 0xFF
            val b = bytes.getOrNull(i + 1)?.toInt()?.and(0xFF)
            val c = bytes.getOrNull(i + 2)?.toInt()?.and(0xFF)
            val n = (a shl 16) or ((b ?: 0) shl 8) or (c ?: 0)
            out.append(B64[(n shr 18) and 63]).append(B64[(n shr 12) and 63])
            out.append(if (b == null) '=' else B64[(n shr 6) and 63])
            out.append(if (c == null) '=' else B64[n and 63])
            i += 3
        }
        return out.toString()
    }

    fun decode(s: String): ByteArray {
        val clean = s.trimEnd('=')
        val out = ByteArray(clean.length * 3 / 4)
        fun at(i: Int) = if (i < clean.length) maxOf(0, B64.indexOf(clean[i])) else 0
        var o = 0
        var i = 0
        while (i < clean.length) {
            val n = (at(i) shl 18) or (at(i + 1) shl 12) or (at(i + 2) shl 6) or at(i + 3)
            if (o < out.size) out[o++] = ((n shr 16) and 255).toByte()
            if (o < out.size) out[o++] = ((n shr 8) and 255).toByte()
            if (o < out.size) out[o++] = (n and 255).toByte()
            i += 4
        }
        return out
    }
}
