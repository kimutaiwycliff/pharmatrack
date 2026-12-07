package co.ke.pharmatrack.domain

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Africa/Nairobi is UTC+3 all year (no DST), as packages/core/src/sync/time.ts assumes. */
object Nairobi {
    val OFFSET: ZoneOffset = ZoneOffset.ofHours(3)
    private val YYMMDD = DateTimeFormatter.ofPattern("yyMMdd").withZone(OFFSET)
    private val RECEIPT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(OFFSET)

    fun yymmdd(ms: Long): String = YYMMDD.format(Instant.ofEpochMilli(ms))
    /** "dd/MM/yyyy HH:mm" as printed on receipts. */
    fun dateTime(ms: Long): String = RECEIPT.format(Instant.ofEpochMilli(ms))
    fun dayStart(ms: Long): Long = Instant.ofEpochMilli(ms).atOffset(OFFSET).toLocalDate().atStartOfDay().toInstant(OFFSET).toEpochMilli()
    fun nextMidnight(ms: Long): Long = dayStart(ms) + 86_400_000L
}

/** Offline receipt numbers: DEVICE-YYMMDD-SEQ, e.g. D01-261012-0007 (packages/core/src/sync/receipt.ts). */
object ReceiptNumber {
    val PATTERN = Regex("^[A-Z0-9]{2,6}-\\d{6}-\\d{4,6}$")

    fun sanitizeDeviceCode(code: String?): String {
        val clean = (code ?: "").uppercase(java.util.Locale.ROOT).replace(Regex("[^A-Z0-9]"), "").take(6)
        return if (clean.length >= 2) clean else "D00"
    }

    fun format(deviceCode: String, atMs: Long, seq: Int): String {
        require(seq in 1..999_999) { "Bad receipt sequence: $seq" }
        return "${sanitizeDeviceCode(deviceCode)}-${Nairobi.yymmdd(atMs)}-${seq.toString().padStart(4, '0')}"
    }

    /** The sequence restarts every Nairobi day. */
    fun nextSeq(prevDateKey: String?, prevSeq: Int, dateKey: String): Int = if (prevDateKey == dateKey) prevSeq + 1 else 1
}
