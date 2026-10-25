package com.hashim.notepad.ui

import android.content.Intent
import android.database.DatabaseUtils
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.MainActivity
import com.hashim.notepad.data.NotePadRepository
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Real FileProvider, encrypted PDF, PDFium, password dialog and Activity recreation. QA data only. */
@RunWith(AndroidJUnit4::class)
class ProtectedViewImportInstrumentedTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun protectedViewSurvivesRecreationAndWrongPasswordWithoutDuplicateImport() {
        val launchedActivity = rule.activity
        val scenarioLaunchIntent = Intent(launchedActivity.intent)
        val context = launchedActivity.applicationContext
        val repo = NotePadRepository.get(context)
        val baseline = DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "notebooks")
        val fixtureDirectory = File(context.cacheDir, "exports").apply { mkdirs() }
        val fixture = File(fixtureDirectory, "view-protected-${UUID.randomUUID()}.pdf")
        PDFBoxResourceLoader.init(context)
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use { content ->
                content.beginText()
                content.setFont(PDType1Font.HELVETICA, 18f)
                content.newLineAtOffset(60f, 700f)
                content.showText("Synthetic protected VIEW fixture")
                content.endText()
            }
            val policy = StandardProtectionPolicy("qa-owner", "qa-open", AccessPermission())
            policy.encryptionKeyLength = 128
            doc.protect(policy)
            doc.save(fixture)
        }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", fixture)
            rule.activityRule.scenario.onActivity { existingActivity ->
                val viewIntent = Intent(existingActivity, MainActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/pdf")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                existingActivity.startActivity(viewIntent)
            }
            rule.waitUntil(20_000) { rule.onAllNodesWithText("Save 1 item").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Save 1 item").performClick()
            rule.waitUntil(30_000) { rule.onAllNodesWithText("Password-protected PDF").fetchSemanticsNodes().isNotEmpty() }
            rule.onNode(hasSetTextAction()).performTextInput("wrong-qa-password")
            rule.onNodeWithText("Open").performClick()
            rule.waitUntil(30_000) {
                rule.onAllNodesWithText("Open").fetchSemanticsNodes().any { it.config.contains(SemanticsProperties.Disabled).not() }
            }
            assertEquals(baseline, DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "notebooks"))
            // The app clears consumed VIEW payloads for replay/privacy safety. ActivityScenario
            // otherwise discards lifecycle events whose Intent.filterEquals no longer matches
            // its original launcher intent. Restore that harmless test-controller identity only;
            // the pending URI/password request still comes from the app's saved-state path.
            rule.runOnUiThread { launchedActivity.intent = Intent(scenarioLaunchIntent) }
            // The ignored onResume left the controller at PAUSED although the app is resumed.
            // Force fresh matching lifecycle events before asking it to recreate the Activity.
            rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            rule.activityRule.scenario.recreate()
            rule.waitUntil(20_000) { rule.onAllNodesWithText("Password-protected PDF").fetchSemanticsNodes().isNotEmpty() }
            val input = rule.onNode(hasSetTextAction()).fetchSemanticsNode()
            assertEquals("", input.config[SemanticsProperties.EditableText].text)
            assertEquals(baseline, DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "notebooks"))
            rule.onNode(hasSetTextAction()).performTextInput("qa-open")
            rule.onNodeWithText("Open").performClick()
            rule.waitUntil(30_000) { DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "notebooks") == baseline + 1 }
            rule.waitForIdle()
            assertEquals(baseline + 1, DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "notebooks"))
            assertTrue(repo.helper.readableDatabase.rawQuery("pragma foreign_key_check", null).use { !it.moveToFirst() })
        } finally {
            fixture.delete()
        }
    }
}
