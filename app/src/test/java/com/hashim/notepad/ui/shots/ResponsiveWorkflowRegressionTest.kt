package com.hashim.notepad.ui.shots

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.ui.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h480dp-land-mdpi", application = Application::class)
class ShortExportRegressionTest : RealAppShotsBase() {
    @Test fun everyExportOptionIsReachableWithLargeTextInLandscape() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.resources.updateConfiguration(Configuration(context.resources.configuration).apply { fontScale = 1.5f }, context.resources.displayMetrics)
        rule.app(ThemeMode.LIGHT)
        rule.tapDesc("More for Cell Biology")
        rule.tap("Browse pages")
        rule.tapDesc("Export notebook as PDF")
        for (label in listOf("From", "To", "Ink", "Images", "Text", "Marks", "Flatten marks")) {
            rule.onAllNodesWithText(label, useUnmergedTree = true).onFirst().performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithText("Export").assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertIsDisplayed()
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi", application = Application::class)
class SplitPickerLazyRegressionTest : RealAppShotsBase() {
    @Test fun largeLibraryOnlyComposesVisibleRowsAndStillScrollsToAnotherNotebook() {
        val repo = NotePadRepository.get(ApplicationProvider.getApplicationContext())
        val primary = runBlocking {
            repeat(80) { repo.createNotebook("Lazy candidate $it", null) }
            repo.notebooks().first().first { it.title == "Cell Biology" }.id
        }
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                SplitPairPickerSheet(repo, primary, onDismiss = {}, onSelectNotebook = {}, onNewLectureNotes = {})
            }
        }
        rule.waitUntil(15_000) {
            rule.onAllNodesWithText("Lazy candidate", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val composed = rule.onAllNodesWithText("Lazy candidate", substring = true).fetchSemanticsNodes().size
        assertTrue("Should compose only visible/prefetched rows, not all 80 candidates: $composed", composed in 1..20)
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Linear Algebra"))
        rule.onNodeWithText("Linear Algebra").assertIsDisplayed().performClick()
    }
}
