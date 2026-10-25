package com.hashim.notepad.pdf

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OcrModelFilesTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun spec(bytes: ByteArray): OcrModelSpec = OcrModelSpec("eng", "test", bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, "")

    @Test fun matchingRevisionNeverReopensSource() {
        val bytes = "verified model".toByteArray()
        val file = File(temporary.root, "eng.traineddata")
        assertTrue(OcrModelFiles.install(file, spec(bytes)) { ByteArrayInputStream(bytes) })
        assertFalse(OcrModelFiles.install(file, spec(bytes)) { throw AssertionError("Must not open an already verified model") })
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun corruptFileIsRepairedWithPinnedBytes() {
        val bytes = "valid revision".toByteArray()
        val file = File(temporary.root, "eng.traineddata").apply { writeText("bad") }
        assertFalse(OcrModelFiles.verify(file, spec(bytes)))
        assertTrue(OcrModelFiles.install(file, spec(bytes)) { ByteArrayInputStream(bytes) })
        assertTrue(OcrModelFiles.verify(file, spec(bytes)))
    }

    @Test fun badReplacementCannotDisplaceActiveWeights() {
        val file = File(temporary.root, "eng.traineddata").apply { writeText("old verified model") }
        val old = file.readBytes()
        val new = "new revision bytes".toByteArray()
        try {
            OcrModelFiles.install(file, spec(new)) { ByteArrayInputStream("wrong bytes".toByteArray()) }
            fail("Invalid model must fail")
        } catch (_: IOException) { }
        assertArrayEquals(old, file.readBytes())
        assertEquals(listOf(file.name), temporary.root.listFiles()!!.map { it.name })
    }

    @Test fun changedRevisionIsAtomicallyInstalled() {
        val file = File(temporary.root, "eng.traineddata").apply { writeText("old model") }
        val bytes = "new pinned revision".toByteArray()
        OcrModelFiles.install(file, spec(bytes)) { ByteArrayInputStream(bytes) }
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(1, temporary.root.listFiles()!!.size)
    }

    @Test fun cancelledCopyLeavesPreviousModelAndNoPartial() {
        val file = File(temporary.root, "eng.traineddata").apply { writeText("old model") }
        val old = file.readBytes()
        val bytes = "new pinned model".toByteArray()
        var checks = 0
        try {
            OcrModelFiles.install(file, spec(bytes), { if (++checks >= 3) throw CancellationException("Stopped") }) {
                ByteArrayInputStream(bytes)
            }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
        assertArrayEquals(old, file.readBytes())
        assertEquals(1, temporary.root.listFiles()!!.size)
    }

    @Test fun oversizedSourceIsRejectedBeforeCommit() {
        val bytes = "model".toByteArray()
        val file = File(temporary.root, "eng.traineddata")
        try {
            OcrModelFiles.install(file, spec(bytes)) { ByteArrayInputStream(bytes + bytes) }
            fail("Oversized source must fail")
        } catch (_: IOException) { }
        assertFalse(file.exists())
        assertTrue(temporary.root.listFiles()!!.isEmpty())
    }

    @Test fun packagedEnglishArabicUrduAssetsMatchPinnedManifest() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(setOf("eng", "ara", "urd"), OcrModelCatalog.bundledModels.keys)
        OcrModelCatalog.bundledModels.values.forEach { model ->
            val target = File(temporary.root, "${model.code}.traineddata")
            OcrModelFiles.install(target, model) { context.assets.open("tessdata/${model.code}.traineddata") }
            assertTrue("Bundled ${model.code} is invalid", OcrModelFiles.verify(target, model))
        }
    }

    @Test fun bundledUrduIsAvailableOfflineButCorruptOptionalWeightsAreUnavailable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val optional = File(context.filesDir, "tessdata/fas.traineddata")
        val previous = optional.takeIf { it.isFile }?.readBytes()
        try {
            optional.parentFile!!.mkdirs()
            optional.writeText("corrupt optional model")
            assertFalse(OcrModelCatalog.isAvailable(context, "fas"))
            assertTrue(OcrModelCatalog.isAvailable(context, "urd"))
            assertFalse(OcrModelCatalog.isAvailable(context, "unknown"))
        } finally {
            if (previous == null) optional.delete() else optional.writeBytes(previous)
        }
    }
}
