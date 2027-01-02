package com.ifyou.axonory.crypto

import kotlin.native.HiddenFromObjC

private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
private const val CHECK_ALPHABET = "$ALPHABET*~\$=U"
private const val DATA_SYMBOLS = 26
private const val GROUP = 4

/**
 * The one secret a person keeps: 128 random bits, never a password. Shown as Crockford Base32, where two zero bits
 * in front make the number equal to the key, with the mod-37 check symbol at the end.
 */
@HiddenFromObjC
class RecoveryKey private constructor(private val bytes: ByteArray) {
    internal fun secret(): ByteArray = bytes

    /** For the person's eyes only. Never log it, save it or put it into a saved state of a screen. */
    fun reveal(): String {
        val symbols = CharArray(DATA_SYMBOLS + 1)
        for (index in 0 until DATA_SYMBOLS) {
            val value = (0 until 5).fold(0) { sum, bit -> (sum shl 1) or bit(index * 5 + bit - PADDING_BITS) }
            symbols[index] = ALPHABET[value]
        }
        symbols[DATA_SYMBOLS] = CHECK_ALPHABET[remainder(bytes)]
        return symbols.concatToString().chunked(GROUP).joinToString("-")
    }

    /** A bit of the key counted from its most significant one. The padding in front is zero. */
    private fun bit(index: Int): Int = if (index < 0) 0 else (bytes[index / 8].toInt() shr (7 - index % 8)) and 1

    /** Overwrites this copy. Managed memory may still hold others. */
    fun wipe() = bytes.fill(0)

    override fun toString() = "RecoveryKey"

    companion object {
        const val BYTES = 16
        private const val PADDING_BITS = 2

        fun generate(primitives: SyncPrimitives): RecoveryKey = RecoveryKey(primitives.random(BYTES))

        fun of(bytes: ByteArray): RecoveryKey {
            require(bytes.size == BYTES)
            return RecoveryKey(bytes.copyOf())
        }

        /** Null when the text is not a recovery key or has a typo. A wrong but well-formed key shows only when it opens nothing. */
        fun parse(text: String): RecoveryKey? {
            val symbols = text.filter { it != '-' && !it.isWhitespace() }
            if (symbols.length != DATA_SYMBOLS + 1) return null
            val values = symbols.take(DATA_SYMBOLS).map { ALPHABET.indexOf(normalized(it)) }
            // Two padding bits leave 3 bits for the first symbol.
            if (values.any { it < 0 } || values.first() > 7) return null
            val bytes = ByteArray(BYTES)
            values.forEachIndexed { index, value ->
                for (bit in 0 until 5) {
                    val at = index * 5 + bit - PADDING_BITS
                    if (at >= 0 && (value shr (4 - bit)) and 1 == 1) {
                        bytes[at / 8] = (bytes[at / 8].toInt() or (1 shl (7 - at % 8))).toByte()
                    }
                }
            }
            if (CHECK_ALPHABET.indexOf(normalized(symbols.last())) != remainder(bytes)) return null
            return RecoveryKey(bytes)
        }

        private fun normalized(symbol: Char): Char = when (symbol) {
            'I', 'i', 'L', 'l' -> '1'
            'O', 'o' -> '0'
            in 'a'..'z' -> symbol - ('a' - 'A')
            else -> symbol
        }

        private fun remainder(bytes: ByteArray): Int = bytes.fold(0) { rest, byte -> (rest * 256 + (byte.toInt() and 0xFF)) % 37 }
    }
}
