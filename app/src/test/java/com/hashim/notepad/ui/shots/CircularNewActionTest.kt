package com.hashim.notepad.ui.shots

import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class CircularNewActionTest : RealAppShotsBase() {
    @Test fun newActionIsSquareSizedCircularAndOpensOnlyOneCreationSheet() {
        rule.app()
        rule.onNodeWithContentDescription("New notebook").assertWidthIsEqualTo(56.dp).assertHeightIsAtLeast(56.dp)
        rule.tapDesc("New notebook")
        rule.onAllNodes(hasText("Add to library") and hasAnyAncestor(isDialog()), useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodes(hasText("New subject") and hasAnyAncestor(isDialog()), useUnmergedTree = true).assertCountEquals(0)
        rule.tapDesc("Close Add to library")
        rule.onNodeWithContentDescription("New notebook").assertIsDisplayed()
    }
}
