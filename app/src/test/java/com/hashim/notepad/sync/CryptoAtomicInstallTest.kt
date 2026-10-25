package com.hashim.notepad.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.After
import org.junit.Before
import org.junit.Test

class CryptoAtomicInstallTest {
    private lateinit var root: File
    private val key = ByteArray(32) { it.toByte() }

    @Before fun setUp() {
        root = Files.createTempDirectory("crypto-install-").toFile()
        Crypto.installHookForTest = null
    }

    @After fun tearDown() {
        Crypto.installHookForTest = null
        root.deleteRecursively()
    }

    @Test fun authenticatedInstallFailureKeepsPreviousFile() {
        val destination = File(root, "asset.pdf").apply { writeText("previous-good") }
        val encrypted = File(root, "download").apply { writeBytes(Crypto.encrypt(key, "new-good".toByteArray())) }
        Crypto.installHookForTest = { _, _ -> error("injected install failure") }

        runCatching { Crypto.decryptFile(key, encrypted, destination) }
            .onSuccess { error("injected install failure was swallowed") }

        assertEquals("previous-good", destination.readText())
        assertFalse(root.listFiles().orEmpty().any { it.name.endsWith(".part") })
    }

    @Test fun successfulInstallReplacesOnlyAfterAuthentication() {
        val destination = File(root, "asset.pdf").apply { writeText("previous-good") }
        val encrypted = File(root, "download").apply { writeBytes(Crypto.encrypt(key, "new-good".toByteArray())) }

        Crypto.decryptFile(key, encrypted, destination)

        assertEquals("new-good", destination.readText())
    }
}
