package co.ke.pharmatrack.domain.printing

/**
 * The owner's receipt branding (Settings → Receipt), as /api/mobile/me sends it
 * (packages/core/src/printing/receiptProfile.ts). Re-validated on the phone
 * because a bad logo raster garbles the printer.
 */
data class ReceiptLogo(val dataUrl: String, val raster: LogoRaster?)

data class ReceiptSettings(
    val displayName: String? = null,
    val showBranch: Boolean = true,
    val showAddress: Boolean = true,
    val showPhone: Boolean = true,
    val showEmail: Boolean = false,
    val showLicence: Boolean = true,
    val kraPin: String? = null,
    val headerLines: List<String> = emptyList(),
    val footerLines: List<String> = listOf(DEFAULT_FOOTER),
    val showCashier: Boolean = true,
    val showCustomer: Boolean = true,
    val showUnitPrice: Boolean = true,
    val qrUrl: String? = null,
    val qrCaption: String? = null,
    val logo: ReceiptLogo? = null,
    val printLogo: Boolean = true,
)

data class ReceiptOrg(val name: String, val registrationNumber: String? = null, val phone: String? = null, val email: String? = null, val address: String? = null)

data class ReceiptProfile(val org: ReceiptOrg, val settings: ReceiptSettings)

data class ReceiptBranch(val name: String? = null, val address: String? = null, val phone: String? = null)

object ReceiptProfiles {
    private const val DISPLAY_NAME = 60; private const val HEADER = 2; private const val FOOTER = 3; private const val LINE = 64
    private const val KRA = 20; private const val QR_URL = 300; private const val QR_CAPTION = 48; private const val LOGO_CHARS = 80_000
    private const val RASTER_W = 576; private const val RASTER_H = 240
    private val WS = Regex("\\s+")
    private val B64 = Regex("^[A-Za-z0-9+/]*={0,2}$")
    private val DATA_URL = Regex("^data:image/(png|jpeg);base64,[A-Za-z0-9+/]+={0,2}$")
    private val QR = Regex("^(https?://|tel:)\\S+$", RegexOption.IGNORE_CASE)

    private fun text(v: Any?, max: Int): String? = (v as? String)?.replace(WS, " ")?.trim()?.take(max)?.ifEmpty { null }
    private fun lines(v: Any?, count: Int): List<String>? = (v as? List<*>)?.mapNotNull { text(it, LINE) }?.take(count)
    private fun flag(v: Any?, fallback: Boolean) = v as? Boolean ?: fallback

    fun validQrUrl(v: Any?): String? = text(v, QR_URL)?.takeIf { QR.matches(it) }

    fun validLogoRaster(v: Any?): LogoRaster? {
        val m = v as? Map<*, *> ?: return null
        val w = (m["width"] as? Number)?.toDouble() ?: return null
        val h = (m["height"] as? Number)?.toDouble() ?: return null
        val data = m["data"] as? String ?: return null
        if (w % 1.0 != 0.0 || w < 8 || w % 8 != 0.0 || w > RASTER_W) return null
        if (h % 1.0 != 0.0 || h < 1 || h > RASTER_H) return null
        val pad = if (data.endsWith("==")) 2 else if (data.endsWith("=")) 1 else 0
        if (data.length % 4 != 0 || !B64.matches(data) || data.length / 4 * 3 - pad != (w.toInt() / 8) * h.toInt()) return null
        return LogoRaster(w.toInt(), h.toInt(), data)
    }

    /** Raw JSON-like settings (maps, lists, strings, numbers, booleans) → settings with defaults. */
    fun normalize(raw: Any?): ReceiptSettings {
        val r = raw as? Map<*, *> ?: return ReceiptSettings()
        val d = ReceiptSettings()
        val logoRaw = r["logo"] as? Map<*, *>
        val dataUrl = (logoRaw?.get("data_url") as? String)?.takeIf { it.length <= LOGO_CHARS && DATA_URL.matches(it) }
        return ReceiptSettings(
            displayName = text(r["display_name"], DISPLAY_NAME),
            showBranch = flag(r["show_branch"], d.showBranch),
            showAddress = flag(r["show_address"], d.showAddress),
            showPhone = flag(r["show_phone"], d.showPhone),
            showEmail = flag(r["show_email"], d.showEmail),
            showLicence = flag(r["show_licence"], d.showLicence),
            kraPin = text(r["kra_pin"], KRA)?.uppercase(java.util.Locale.ROOT),
            headerLines = lines(r["header_lines"], HEADER) ?: d.headerLines,
            footerLines = lines(r["footer_lines"], FOOTER) ?: d.footerLines,
            showCashier = flag(r["show_cashier"], d.showCashier),
            showCustomer = flag(r["show_customer"], d.showCustomer),
            showUnitPrice = flag(r["show_unit_price"], d.showUnitPrice),
            qrUrl = validQrUrl(r["qr_url"]),
            qrCaption = text(r["qr_caption"], QR_CAPTION),
            logo = dataUrl?.let { ReceiptLogo(it, validLogoRaster(logoRaw["raster"])) },
            printLogo = flag(r["print_logo"], d.printLogo),
        )
    }

    private fun same(a: String?, b: String?) = !a.isNullOrEmpty() && !b.isNullOrEmpty() && a.trim().lowercase() == b.trim().lowercase()
    private fun or(vararg v: String?): String? = v.firstOrNull { !it.isNullOrEmpty() } ?: v.last()

    fun apply(doc: ReceiptDoc, profile: ReceiptProfile?, branch: ReceiptBranch? = null): ReceiptDoc {
        if (profile == null) return doc
        val (org, s) = profile
        val shopName = or(s.displayName, org.name, doc.shopName)!!
        val branchName = branch?.name ?: doc.branchName
        return doc.copy(
            shopName = shopName,
            branchName = if (s.showBranch && !branchName.isNullOrEmpty() && !same(branchName, shopName)) branchName else null,
            address = if (s.showAddress) or(branch?.address, doc.address, org.address) else null,
            phone = if (s.showPhone) or(branch?.phone, doc.phone, org.phone) else null,
            email = if (s.showEmail) org.email else null,
            registration = if (s.showLicence && !org.registrationNumber.isNullOrEmpty()) "Licence No: ${org.registrationNumber}" else null,
            kraPin = s.kraPin,
            headerLines = s.headerLines,
            footerLines = s.footerLines,
            cashier = if (s.showCashier) doc.cashier else null,
            customer = if (s.showCustomer) doc.customer else null,
            lines = if (s.showUnitPrice) doc.lines else doc.lines.map { it.copy(unitPriceCents = null) },
            qrData = s.qrUrl,
            qrCaption = if (!s.qrUrl.isNullOrEmpty()) s.qrCaption else null,
            logoDataUrl = s.logo?.dataUrl,
            logoRaster = if (s.printLogo) s.logo?.raster else null,
        )
    }
}
