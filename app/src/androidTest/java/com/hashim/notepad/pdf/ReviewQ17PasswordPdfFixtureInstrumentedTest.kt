package com.hashim.notepad.pdf

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.data.NotePadRepository
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Executable native password-fixture gate. The synthetic encrypted source is generated locally
 * and never leaves the device. Compilation alone is not evidence this test has executed.
 */
@RunWith(AndroidJUnit4::class)
class ReviewQ17PasswordPdfFixtureInstrumentedTest {
    @Test
    fun generatedEncryptedPdfImportsWithExactPasswordAndVaultRoundTrips() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PDFBoxResourceLoader.init(context)
        val fixture = File(context.cacheDir, "q17-password-fixture.pdf")
        val password = "q17 exact / password"
        val databaseName = "q17-password-fixture.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        try {
            PDDocument().use { document ->
                document.addPage(PDPage())
                val permissions = AccessPermission()
                val policy = StandardProtectionPolicy("q17-owner", password, permissions).apply {
                    setEncryptionKeyLength(128)
                    setPreferAES(true)
                }
                document.protect(policy)
                document.save(fixture)
            }

            val importer = PdfImporter(
                context = context,
                repo = repo,
                inputFactory = { fixture.inputStream() },
                queueAutomaticOcr = {},
            )
            val notebookId = importer.importAsNotebook(
                android.net.Uri.parse("content://q17/generated-password.pdf"),
                password = password,
            )
            val asset = repo.pages(notebookId).first().single().assetId?.let { repo.asset(it) }
            check(asset != null && PdfPasswordVault(context).read(asset.id) == password)
        } finally {
            repo.helper.close()
            fixture.delete()
            context.deleteDatabase(databaseName)
        }
    }
}
