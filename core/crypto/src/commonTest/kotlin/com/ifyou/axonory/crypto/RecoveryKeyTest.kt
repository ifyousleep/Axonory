package com.ifyou.axonory.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RecoveryKeyTest {
    private val bytes = ByteArray(16) { (it * 17).toByte() }
    private val words = "0024-H36H-2NCS-VRH6-DAQF-6DVV-QZW"

    @Test fun readsWhatItShows() {
        for (seed in 0 until 500) {
            val key = ByteArray(16) { (seed * 31 + it * it * 7 + seed * it).toByte() }
            assertContentEquals(key, assertNotNull(RecoveryKey.parse(RecoveryKey.of(key).reveal())).secret())
        }
    }

    @Test fun forgivesHandwriting() {
        assertEquals(words, RecoveryKey.of(bytes).reveal())
        val typed =
            listOf(
                words.lowercase(),
                words.replace("-", ""),
                " ${words.replace('-', ' ')}\n",
                words.replace('0', 'o'),
                words.replace('0', 'O'),
            )
        for (text in typed) assertContentEquals(bytes, RecoveryKey.parse(text)?.secret(), text)
        val ones = RecoveryKey.of(ByteArray(16) { 0x08 }).reveal()
        for (letter in "IiLl") assertEquals(ones, RecoveryKey.parse(ones.replace('1', letter))?.reveal())
    }

    @Test fun noticesEveryWrongSymbolAndEverySwap() {
        val symbols = words.replace("-", "")
        for (index in 0 until symbols.length) {
            for (other in "0123456789ABCDEFGHJKMNPQRSTVWXYZ*~\$=U") {
                if (other != symbols[index]) assertNull(RecoveryKey.parse(symbols.replaceRange(index, index + 1, other.toString())))
            }
        }
        for (index in 0 until symbols.length - 2) {
            if (symbols[index] == symbols[index + 1]) continue
            val swapped = symbols.replaceRange(index, index + 2, "${symbols[index + 1]}${symbols[index]}")
            assertNull(RecoveryKey.parse(swapped))
        }
    }

    @Test fun refusesOtherTexts() {
        val symbols = words.replace("-", "")
        for (text in listOf("", "-", symbols.drop(1), symbols + "0", "password", "я".repeat(27), "U" + symbols.drop(1))) {
            assertNull(RecoveryKey.parse(text), text)
        }
        // The same number with a padding bit set has more than 128 bits, whatever its check symbol says.
        for (check in "0123456789ABCDEFGHJKMNPQRSTVWXYZ*~\$=U") assertNull(RecoveryKey.parse("8" + symbols.substring(1, 26) + check))
    }

    @Test fun acceptsUOnlyAsTheCheckSymbol() {
        // 36 is the remainder of a key whose number is 36.
        val key = RecoveryKey.of(ByteArray(16).also { it[15] = 36 })
        assertEquals('U', key.reveal().last())
        assertNotNull(RecoveryKey.parse(key.reveal().lowercase()))
    }

    @Test fun neverPrintsItself() {
        val key = RecoveryKey.of(bytes)
        assertEquals("RecoveryKey", "$key")
        key.wipe()
        assertFalse(key.secret().any { it != 0.toByte() })
    }
}
