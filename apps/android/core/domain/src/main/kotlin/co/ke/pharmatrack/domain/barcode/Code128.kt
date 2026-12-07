package co.ke.pharmatrack.domain.barcode

/** packages/core/src/barcode/code128.ts: Code 128 set B for product labels (checked against fixtures/code128.json). */
object Code128 {
    private val BARS = listOf(
        "11011001100", "11001101100", "11001100110", "10010011000", "10010001100",
        "10001001100", "10011001000", "10011000100", "10001100100", "11001001000",
        "11001000100", "11000100100", "10110011100", "10011011100", "10011001110",
        "10111001100", "10011101100", "10011100110", "11001110010", "11001011100",
        "11001001110", "11011100100", "11001110100", "11101101110", "11101001100",
        "11100101100", "11100100110", "11101100100", "11100110100", "11100110010",
        "11011011000", "11011000110", "11000110110", "10100011000", "10001011000",
        "10001000110", "10110001000", "10001101000", "10001100010", "11010001000",
        "11000101000", "11000100010", "10110111000", "10110001110", "10001101110",
        "10111011000", "10111000110", "10001110110", "11101110110", "11010001110",
        "11000101110", "11011101000", "11011100010", "11011101110", "11101011000",
        "11101000110", "11100010110", "11101101000", "11101100010", "11100011010",
        "11101111010", "11001000010", "11110001010", "10100110000", "10100001100",
        "10010110000", "10010000110", "10000101100", "10000100110", "10110010000",
        "10110000100", "10011010000", "10011000010", "10000110100", "10000110010",
        "11000010010", "11001010000", "11110111010", "11000010100", "10001111010",
        "10100111100", "10010111100", "10010011110", "10111100100", "10011110100",
        "10011110010", "11110100100", "11110010100", "11110010010", "11011011110",
        "11011110110", "11110110110", "10101111000", "10100011110", "10001011110",
        "10111101000", "10111100010", "11110101000", "11110100010", "10111011110",
        "10111101110", "11101011110", "11110101110", "11010000100", "11010010000",
        "11010011100", "1100011101011",
    )
    private const val START_B = 104
    private const val STOP = 106
    private const val MODULO = 103

    private fun widths(pattern: String): List<Int> {
        val out = mutableListOf<Int>(); var run = 1
        for (i in 1..pattern.length) {
            if (i < pattern.length && pattern[i] == pattern[i - 1]) run++ else { out += run; run = 1 }
        }
        return out
    }

    /** Module widths, bar first, alternating bar/space. Throws on empty text or characters outside ASCII 32–126. */
    fun encode(text: String): List<Int> {
        require(text.isNotEmpty()) { "encodeCode128B: text must not be empty" }
        val values = text.map { ch ->
            require(ch.code in 32..126) { "encodeCode128B: unsupported character \"$ch\" (Set B covers ASCII 32-126)" }
            ch.code - 32
        }
        var checksum = START_B
        values.forEachIndexed { i, v -> checksum += v * (i + 1) }
        checksum %= MODULO
        return (listOf(START_B) + values + listOf(checksum, STOP)).flatMap { widths(BARS[it]) }
    }

    /** True when [text] can be printed as a label barcode. */
    fun canEncode(text: String?) = !text.isNullOrEmpty() && text.all { it.code in 32..126 }

    data class Bar(val x: Float, val width: Float)

    /** Bars only (spaces are gaps), scaled by [moduleWidth]. */
    fun bars(widths: List<Int>, moduleWidth: Float): List<Bar> {
        val out = mutableListOf<Bar>(); var x = 0f
        widths.forEachIndexed { i, w -> val width = w * moduleWidth; if (i % 2 == 0) out += Bar(x, width); x += width }
        return out
    }
}
