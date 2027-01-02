package com.ifyou.axonory.files

import com.ifyou.axonory.contract.SyncCryptoContract
import com.ifyou.axonory.crypto.TinkPrimitives
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class SyncCryptoTest {
    private val tink = TinkPrimitives()

    @Test fun tinkKeepsTheContract() = SyncCryptoContract.verify(tink)

    @Test fun tinkAnswersItself() {
        val first = SyncCryptoContract.writeExchange(tink, "android")
        SyncCryptoContract.readExchange(tink, "android", first)
        SyncCryptoContract.readExchange(tink, "macos", SyncCryptoContract.answerExchange(tink, "macos", first))
    }

    /** The two Android steps of scripts/sync-exchange.sh. CryptoKit reads and answers between them. */
    @Test fun exchangesWithTheMac() {
        val folder = System.getProperty("axonory.syncExchange")?.let(::File)
        assumeTrue("Run scripts/sync-exchange.sh", folder != null)
        val answer = File(folder, "macos.txt")
        if (answer.isFile) {
            SyncCryptoContract.readExchange(tink, "macos", answer.readText())
        } else {
            File(folder, "android.txt").writeText(SyncCryptoContract.writeExchange(tink, "android"))
        }
    }
}
