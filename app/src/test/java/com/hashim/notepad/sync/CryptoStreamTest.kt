package com.hashim.notepad.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class CryptoStreamTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = Random(7).nextBytes(32)
    private val plain = Random(11).nextBytes(300_000) // several 64 KB chunks plus a partial one

    @Test fun streamedEncryptionUsesTheExistingWireFormat() {
        val out = ByteArrayOutputStream()
        Crypto.encryptStream(key, ByteArrayInputStream(plain), out)
        val blob = out.toByteArray()
        assertEquals(Crypto.encryptedSize(plain.size.toLong()), blob.size.toLong())
        assertArrayEquals("other devices decrypt it with the one-shot decrypt", plain, Crypto.decrypt(key, blob))
    }

    @Test fun fileDecryptionReadsOneShotCiphertext() {
        val enc = tmp.newFile("a.download").apply { writeBytes(Crypto.encrypt(key, plain)) }
        val target = java.io.File(tmp.root, "a.pdf")
        Crypto.decryptFile(key, enc, target)
        assertArrayEquals(plain, target.readBytes())
        assertFalse(java.io.File(tmp.root, "a.pdf.part").exists())
    }

    @Test fun tamperedDownloadNeverBecomesAnAsset() {
        val blob = Crypto.encrypt(key, plain).also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        val enc = tmp.newFile("b.download").apply { writeBytes(blob) }
        val target = java.io.File(tmp.root, "b.pdf")
        try {
            Crypto.decryptFile(key, enc, target)
            fail("tampered ciphertext must not decrypt")
        } catch (expected: Exception) {
        }
        assertFalse(target.exists())
        assertFalse(java.io.File(tmp.root, "b.pdf.part").exists())
    }
}
