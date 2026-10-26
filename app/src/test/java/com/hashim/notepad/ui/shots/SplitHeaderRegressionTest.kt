package com.hashim.notepad.ui.shots

import android.app.Application
import android.content.Context
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.recognition.InkRecognizer
import com.hashim.notepad.ui.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

abstract class SplitHeaderRegressionBase : RealAppShotsBase() {
    @Test fun narrowSplitPaneKeepsHeaderActionsVisible() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val repo=NotePadRepository.get(context)
        val pair=runBlocking {
            val notebooks=repo.notebooks().first()
            repo.saveSplitPair(notebooks.first{it.title=="Cell Biology"}.id,notebooks.first{it.title=="Linear Algebra"}.id,0.33f)
        }
        val page=runBlocking{repo.pages(pair.leftNotebookId).first().first().id}
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT,dynamic=false) {
                SplitViewScreen(repo=repo,recognizer=InkRecognizer(),persistScope=rememberCoroutineScope(),openedNotebookId=pair.leftNotebookId,openedPageId=page,onClose={_,_->})
            }
        }
        rule.waitUntil(20000){rule.onAllNodesWithContentDescription("Fountain",useUnmergedTree=true).fetchSemanticsNodes().size==2}
        rule.settle()
        val actions=rule.onAllNodesWithContentDescription("More editor actions",useUnmergedTree=true)
        assertEquals(2,actions.fetchSemanticsNodes().size)
        for(i in 0..1) {
            val node=actions[i];val bounds=node.fetchSemanticsNode().boundsInRoot
            node.assertIsDisplayed()
            assertTrue("Pane $i action clipped: $bounds",bounds.width>=40f && bounds.height>=40f)
        }
    }
}
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="w840dp-h600dp-normal-long-notround-land-mdpi-keyshidden-nonav",application=Application::class)
class Split840RegressionTest : SplitHeaderRegressionBase()
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="w1280dp-h800dp-normal-long-notround-land-mdpi-keyshidden-nonav",application=Application::class)
class Split1280RegressionTest : SplitHeaderRegressionBase()
