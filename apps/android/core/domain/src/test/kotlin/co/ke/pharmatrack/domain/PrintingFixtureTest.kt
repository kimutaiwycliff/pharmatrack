package co.ke.pharmatrack.domain

import co.ke.pharmatrack.domain.printing.Align
import co.ke.pharmatrack.domain.printing.Base64Lenient
import co.ke.pharmatrack.domain.printing.EscPos
import co.ke.pharmatrack.domain.printing.Health
import co.ke.pharmatrack.domain.printing.LogoRaster
import co.ke.pharmatrack.domain.printing.Paper
import co.ke.pharmatrack.domain.printing.PrinterReplies
import co.ke.pharmatrack.domain.printing.ReceiptBranch
import co.ke.pharmatrack.domain.printing.ReceiptDoc
import co.ke.pharmatrack.domain.printing.ReceiptLine
import co.ke.pharmatrack.domain.printing.ReceiptOrg
import co.ke.pharmatrack.domain.printing.ReceiptProfile
import co.ke.pharmatrack.domain.printing.ReceiptProfiles
import co.ke.pharmatrack.domain.printing.Receipts
import co.ke.pharmatrack.domain.printing.toPrinterText
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test

private fun JsonElement?.str(): String? = if (this == null || this is JsonNull) null else jsonPrimitive.contentOrNull
private fun JsonElement?.lng(): Long? = if (this == null || this is JsonNull) null else jsonPrimitive.long
private fun JsonElement?.strs(): List<String>? = if (this == null || this is JsonNull) null else jsonArray.map { it.jsonPrimitive.content }
private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun JsonElement.strings() = jsonArray.map { it.jsonPrimitive.content }

/** JSON → plain Kotlin values, like JS sees them. */
private fun JsonElement.plain(): Any? = when (this) {
    is JsonNull -> null
    is JsonObject -> mapValues { it.value.plain() }
    is JsonArray -> map { it.plain() }
    is JsonPrimitive -> if (isString) content else booleanOrNull ?: doubleOrNull
}

private fun doc(e: JsonElement): ReceiptDoc {
    val o = e.jsonObject
    return ReceiptDoc(
        shopName = o["shopName"].str()!!, branchName = o["branchName"].str(), address = o["address"].str(), phone = o["phone"].str(),
        email = o["email"].str(), registration = o["registration"].str(), kraPin = o["kraPin"].str(), headerLines = o["headerLines"].strs(),
        receiptNumber = o["receiptNumber"].str()!!, dateText = o["dateText"].str()!!, cashier = o["cashier"].str(), customer = o["customer"].str(),
        lines = o["lines"]!!.jsonArray.map { l -> val x = l.jsonObject
            ReceiptLine(x["name"].str()!!, x["qtyLabel"].str()!!, x["totalCents"].lng()!!, x["discountCents"].lng(), x["unitPriceCents"].lng()) },
        subtotalCents = o["subtotalCents"].lng()!!, discountCents = o["discountCents"].lng()!!, totalCents = o["totalCents"].lng()!!,
        paymentLabel = o["paymentLabel"].str()!!, paidCents = o["paidCents"].lng(), changeCents = o["changeCents"].lng(),
        owedCents = o["owedCents"].lng(), customerPhone = o["customerPhone"].str(), mpesaReference = o["mpesaReference"].str(),
        footer = o["footer"].str(), footerLines = o["footerLines"].strs(), qrData = o["qrData"].str(), qrCaption = o["qrCaption"].str(),
        logoRaster = o["logoRaster"]?.takeIf { it !is JsonNull }?.jsonObject?.let { LogoRaster(it["width"]!!.jsonPrimitive.int, it["height"]!!.jsonPrimitive.int, it["data"].str()!!) },
    )
}

private fun profile(e: JsonElement): ReceiptProfile? {
    if (e is JsonNull) return null
    val o = e.jsonObject
    val org = o["org"]!!.jsonObject
    return ReceiptProfile(
        ReceiptOrg(org["name"].str()!!, org["registration_number"].str(), org["phone"].str(), org["email"].str(), org["address"].str()),
        ReceiptProfiles.normalize(o["settings"]!!.plain()),
    )
}

class PrintingFixtureTest {
    private val docs by lazy { Fixtures.load("printing", "docs").associate { it.input.jsonPrimitive.content to doc(it.expected!!) } }

    @Test fun toPrinterText() = checkAll(Fixtures.load("printing", "toPrinterText"), { toPrinterText(it.input.jsonPrimitive.content) }, { g, w -> g == w.jsonPrimitive.content })

    @Test fun wrapText() = checkAll(Fixtures.load("printing", "wrapText"),
        { Receipts.wrapText(it.input.pair[0].jsonPrimitive.content, it.input.pair[1].jsonPrimitive.int) }, { g, w -> g == w.strings() })

    @Test fun pairLine() = checkAll(Fixtures.load("printing", "pairLine"),
        { Receipts.pairLine(it.input.pair[0].jsonPrimitive.content, it.input.pair[1].jsonPrimitive.content, it.input.pair[2].jsonPrimitive.int) },
        { g, w -> g == w.jsonPrimitive.content })

    @Test fun ops() = checkAll(Fixtures.load("printing", "ops"), { c ->
        val e = EscPos()
        when (c.input.jsonPrimitive.content) {
            "init" -> e.init(); "size09" -> e.size(0.0, 9.0); "size22" -> e.size(2.0, 2.0); "size1614" -> e.size(1.6, 1.4)
            "feedNeg" -> e.feed(-1); "feed300" -> e.feed(300); "alignL" -> e.align(Align.Left); "alignC" -> e.align(Align.Center); "alignR" -> e.align(Align.Right)
            "bold" -> e.bold(true).bold(false); "raster" -> e.raster(9, 50, ByteArray(100) { it.toByte() })
            "rasterShort" -> e.raster(16, 3, byteArrayOf(1, 2, 3)); "drawer" -> e.openDrawer(); "cut" -> e.cut()
            "status1" -> e.raw(EscPos.statusRequest(1)); "status4" -> e.raw(EscPos.statusRequest(4))
        }
        hex(e.bytes())
    }, { g, w -> g == w.jsonPrimitive.content })

    @Test fun receiptRows() = checkAll(Fixtures.load("printing", "receiptRows"), { c ->
        Receipts.rows(docs.getValue(c.input.pair[0].jsonPrimitive.content), Paper.of(c.input.pair[1].jsonPrimitive.content))
    }, { g, w ->
        g.size == w.jsonArray.size && g.zip(w.jsonArray).all { (r, x) -> val o = x.jsonObject
            r.text == o["text"].str() && r.align.name.lowercase() == o["align"].str() && r.bold == o["bold"]!!.jsonPrimitive.boolean && r.big == o["big"]!!.jsonPrimitive.boolean }
    })

    @Test fun receiptPreview() = checkAll(Fixtures.load("printing", "receiptPreview"),
        { c -> Receipts.preview(docs.getValue(c.input.pair[0].jsonPrimitive.content), Paper.of(c.input.pair[1].jsonPrimitive.content)) },
        { g, w -> g == w.strings() })

    /** Byte-identical receipts, except QR codes (different encoder; checked separately). */
    @Test fun encodeReceipt() = checkAll(Fixtures.load("printing", "encodeReceipt"), { c ->
        val o = c.input.jsonObject
        hex(Receipts.encode(docs.getValue(o["doc"].str()!!), Receipts.EncodeOptions(
            Paper.of(o["paper"].str()), openDrawer = o["openDrawer"]?.jsonPrimitive?.booleanOrNull ?: false,
            cut = o["cut"]?.jsonPrimitive?.booleanOrNull ?: true, copies = o["copies"]?.jsonPrimitive?.double ?: 1.0)))
    }, { g, w -> g == w.jsonPrimitive.content })

    @Test fun encodeTestPage() = checkAll(Fixtures.load("printing", "encodeTestPage"),
        { c -> hex(Receipts.testPage(Paper.of(c.input.pair[0].jsonPrimitive.content), c.input.pair[1].jsonPrimitive.content, c.input.pair[2].str(), "15/10/2026 14:05")) },
        { g, w -> g == w.jsonPrimitive.content })

    /** Same size as the TS QR (same version and quiet zone), and it decodes back to the data. */
    @Test fun qrRaster() = checkAll(Fixtures.load("printing", "qrRaster"), { c ->
        val data = c.input.pair[0].jsonPrimitive.content
        val q = Receipts.qrRaster(data, c.input.pair[1].jsonPrimitive.int, c.input.pair[2].jsonPrimitive.int)
        val rowBytes = q.width / 8
        val px = IntArray(q.width * q.height) { i -> val x = i % q.width; val y = i / q.width
            if ((q.data[y * rowBytes + (x shr 3)].toInt() and (0x80 ushr (x and 7))) != 0) 0xFF000000.toInt() else -1 }
        val decoded = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(q.width, q.height, px)))).text
        Triple(q.width, q.height, decoded == data)
    }, { g, w -> g.first == w.jsonObject["width"]!!.jsonPrimitive.int && g.second == w.jsonObject["height"]!!.jsonPrimitive.int && g.third })

    @Test fun applyReceiptProfile() = checkAll(Fixtures.load("printing", "applyReceiptProfile"), { c ->
        val o = c.input.jsonObject
        val b = o["branch"]?.takeIf { it !is JsonNull }?.jsonObject?.let { ReceiptBranch(it["name"].str(), it["address"].str(), it["phone"].str()) }
        Receipts.preview(ReceiptProfiles.apply(doc(o["doc"]!!), profile(o["profile"]!!), b), Paper.MM80)
    }, { g, w -> g == w.strings() })

    @Test fun normalizeReceiptSettings() = checkAll(Fixtures.load("printing", "normalizeReceiptSettings"), { c -> ReceiptProfiles.normalize(c.input.plain()) }, { g, w ->
        val o = w.jsonObject
        g.displayName == o["display_name"].str() && g.kraPin == o["kra_pin"].str() && g.headerLines == o["header_lines"].strs() &&
            g.footerLines == o["footer_lines"].strs() && g.qrUrl == o["qr_url"].str() && g.qrCaption == o["qr_caption"].str() &&
            g.showEmail == o["show_email"]!!.jsonPrimitive.boolean && (g.logo == null) == (o["logo"] is JsonNull)
    })

    @Test fun validQrUrl() = checkAll(Fixtures.load("printing", "validQrUrl"), { ReceiptProfiles.validQrUrl(it.input.jsonPrimitive.content) }, { g, w -> g == w.str() })

    @Test fun base64() = checkAll(Fixtures.load("printing", "base64"), { c -> val b = Base64Lenient.decode(c.input.jsonPrimitive.content); hex(b) to Base64Lenient.encode(b) },
        { g, w -> g.first == w.jsonObject["hex"].str() && g.second == w.jsonObject["back"].str() })

    @Test fun isStatusByte() = checkAll(Fixtures.load("printing", "isStatusByte"), { Health.isStatusByte(it.input.jsonPrimitive.int) }, { g, w -> g == w.jsonPrimitive.boolean })

    @Test fun printerHealth() = checkAll(Fixtures.load("printing", "printerHealth"), { c ->
        val o = c.input.jsonObject
        val r = o["r"]?.takeIf { it !is JsonNull }?.jsonObject?.let { PrinterReplies(it["reachable"]!!.jsonPrimitive.boolean,
            it["printer"].lng()?.toInt(), it["offline"].lng()?.toInt(), it["paper"].lng()?.toInt(), it["error"].str()) }
        Health.printer(r, o["configured"]!!.jsonPrimitive.boolean)
    }, { g, w -> g.tone.name.lowercase() == w.jsonObject["tone"].str() && g.label == w.jsonObject["label"].str() && g.detail == w.jsonObject["detail"].str() })

    @Test fun scannerHealth() = checkAll(Fixtures.load("printing", "scannerHealth"), { c ->
        val o = c.input.jsonObject
        Health.scanner(o["connected"]?.jsonPrimitive?.booleanOrNull, o["name"].str(), o["lastScanAt"].lng(), 1_000_000)
    }, { g, w -> g.tone.name.lowercase() == w.jsonObject["tone"].str() && g.label == w.jsonObject["label"].str() && g.detail == w.jsonObject["detail"].str() })

    @Test fun receiptNumber() = checkAll(Fixtures.load("printing", "receiptNumber"),
        { c -> ReceiptNumber.format(c.input.pair[0].jsonPrimitive.content, c.input.pair[1].jsonPrimitive.long, c.input.pair[2].jsonPrimitive.int) },
        { g, w -> g == w.jsonPrimitive.content })

    @Test fun sanitizeDeviceCode() = checkAll(Fixtures.load("printing", "sanitizeDeviceCode"), { ReceiptNumber.sanitizeDeviceCode(it.input.jsonPrimitive.content) }, { g, w -> g == w.jsonPrimitive.content })

    @Test fun nextReceiptSeq() = checkAll(Fixtures.load("printing", "nextReceiptSeq"), { c ->
        val p = c.input.pair[0].takeIf { it !is JsonNull }?.jsonObject
        ReceiptNumber.nextSeq(p?.get("dateKey").str(), p?.get("lastSeq")?.jsonPrimitive?.int ?: 0, c.input.pair[1].jsonPrimitive.content)
    }, { g, w -> g == w.jsonPrimitive.int })

    @Test fun nairobiDateTime() = assertEquals("15/10/2026 14:05", Nairobi.dateTime(java.time.Instant.parse("2026-10-15T11:05:00Z").toEpochMilli()))
}
