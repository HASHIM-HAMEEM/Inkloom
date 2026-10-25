package com.hashim.notepad.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class TypedTextEditorTest {
    @get:Rule val rule = createComposeRule()

    private class RecordingClipboard : ClipboardManager {
        var writes = 0
        var reads = 0
        var lastText: AnnotatedString? = null

        override fun getText(): AnnotatedString? {
            reads++
            return lastText
        }

        override fun setText(annotatedString: AnnotatedString) {
            writes++
            lastText = annotatedString
        }
    }

    private fun setEditor(initial: TextFieldValue, clipboard: RecordingClipboard, fontScale: Float = 1f) {
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalClipboardManager provides clipboard,
                    LocalDensity provides Density(baseDensity.density, fontScale),
                ) {
                    var value by remember { mutableStateOf(initial) }
                    NoteTextEditor(
                        value = value,
                        onValueChange = { value = it },
                        placeholder = "Type here",
                    )
                }
            }
        }
    }

    @Test
    fun copyAllPreservesExactMultilineUnicodeThroughExplicitWrite() {
        val clipboard = RecordingClipboard().apply { lastText = AnnotatedString("old clipboard") }
        val text = "  سَلَام 👩🏽‍💻\nCafé\nsecond line  "
        setEditor(TextFieldValue(text), clipboard)

        rule.onNodeWithText("Copy all").performClick()

        assertEquals(text, clipboard.lastText?.text)
        assertEquals(1, clipboard.writes)
        // The custom action writes its known payload; it does not need to read the clipboard.
        assertEquals(0, clipboard.reads)
        rule.onNodeWithText("Copied all text").assertDoesNotExist()
        rule.onAllNodes(hasSetTextAction()).onFirst().assertTextEquals(text)
    }

    @Test
    fun reversedSelectionCopiesOnlyExactSelectedRange() {
        val clipboard = RecordingClipboard()
        val text = "zero العربية 👩🏽‍💻 combining é end"
        val selectedStart = text.indexOf("combining")
        val selectedEnd = selectedStart + "combining é".length
        setEditor(TextFieldValue(text, selection = TextRange(selectedEnd, selectedStart)), clipboard)

        rule.onNodeWithText("Copy").performClick()

        assertEquals("combining é", clipboard.lastText?.text)
        assertEquals(1, clipboard.writes)
        assertEquals(0, clipboard.reads)
        rule.onNodeWithText("Copied selection").assertDoesNotExist()
        rule.onAllNodes(hasSetTextAction()).onFirst().assertTextEquals(text)
    }

    @Test
    @Config(sdk = [35], shadows = [HostTextMagnifierShadow::class], application = android.app.Application::class)
    fun nativeLongPressSelectsWordAndExplicitCopyUsesExactClipboardPayload() {
        val clipboard = RecordingClipboard()
        setEditor(TextFieldValue("word"), clipboard)

        val editorField = rule.onAllNodes(hasSetTextAction()).onFirst()
        editorField.performClick()
        val layouts = mutableListOf<TextLayoutResult>()
        editorField.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(layouts))
        }
        // The field is multiline: its geometric center is blank space, not the first text line.
        // Target the real glyph rectangle plus the existing FieldBox's content padding instead.
        val contentPadding = with(rule.density) { Offset(16.dp.toPx(), 13.dp.toPx()) }
        val wordPoint = layouts.single().getBoundingBox(1).center + contentPadding
        editorField.performTouchInput { longClick(wordPoint) }
        editorField.assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(0, 4)))

        // A real touch selection changes the action from Copy all to Copy; no seeded selection is
        // used for this path. The explicit action then verifies the exact selected clipboard text.
        val readsBeforeCopy = clipboard.reads
        rule.onNodeWithText("Copy").assertIsDisplayed().performClick()
        assertEquals("word", clipboard.lastText?.text)
        assertEquals(1, clipboard.writes)
        assertEquals(readsBeforeCopy, clipboard.reads)
        editorField.assertTextEquals("word")
    }

    @Test
    fun selectAllChangesSelectionOnlyAndNextTypingReplacesMultilineText() {
        val clipboard = RecordingClipboard()
        val text = "first line\nثاني سطر"
        setEditor(TextFieldValue(text), clipboard)

        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("Copy").performClick()
        assertEquals(text, clipboard.lastText?.text)
        assertEquals(1, clipboard.writes)

        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("replacement 👩🏽‍💻")
        rule.onAllNodes(hasSetTextAction()).onFirst().assertTextEquals("replacement 👩🏽‍💻")
    }

    @Test
    fun emptyEditorDisablesCopyAndSelectAll() {
        val clipboard = RecordingClipboard()
        setEditor(TextFieldValue(""), clipboard)

        rule.onNodeWithText("Copy all").assertIsNotEnabled()
        rule.onNodeWithText("Select all").assertIsNotEnabled()
        assertNull(clipboard.lastText)
        assertEquals(0, clipboard.writes)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp", application = android.app.Application::class)
    fun compactPhoneStacksEditorActionsWithinTheRoot() {
        val clipboard = RecordingClipboard()
        setEditor(TextFieldValue("compact phone text"), clipboard)

        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val selectAll = rule.onNodeWithText("Select all").fetchSemanticsNode().boundsInRoot
        val copyAll = rule.onNodeWithText("Copy all").fetchSemanticsNode().boundsInRoot

        assertTrue("Select all is clipped by the root: $selectAll vs $root", selectAll.left >= root.left)
        assertTrue("Select all is clipped by the root: $selectAll vs $root", selectAll.right <= root.right)
        assertTrue("Copy all is clipped by the root: $copyAll vs $root", copyAll.left >= root.left)
        assertTrue("Copy all is clipped by the root: $copyAll vs $root", copyAll.right <= root.right)
        assertTrue("Compact actions should stack vertically: $selectAll then $copyAll", copyAll.top >= selectAll.bottom)
    }

    @Test
    @Config(sdk = [32], application = android.app.Application::class)
    fun api32CopyShowsInlineFeedback() {
        val clipboard = RecordingClipboard()
        setEditor(TextFieldValue("legacy feedback"), clipboard)

        rule.onNodeWithText("Copy all").performClick()

        rule.onNodeWithText("Copied all text").assertIsDisplayed()
    }

    @Test
    fun api35CopyReliesOnSystemFeedbackWithoutInlineDuplicate() {
        val clipboard = RecordingClipboard()
        setEditor(TextFieldValue("system feedback"), clipboard)

        rule.onNodeWithText("Copy all").performClick()

        rule.onNodeWithText("Copied all text").assertDoesNotExist()
        rule.onNodeWithText("Copied selection").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h640dp", application = android.app.Application::class)
    fun rtlLargeFontKeepsEditorActionsInsideRootWithoutClipping() {
        val clipboard = RecordingClipboard()
        setEditor(TextFieldValue("نص عربي طويل\nsecond line"), clipboard, fontScale = 1.5f)

        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        listOf("Select all", "Copy all").forEach { label ->
            rule.onNodeWithText(label).assertIsDisplayed()
            val bounds = rule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
            assertTrue("$label is clipped on the start edge: $bounds vs $root", bounds.left >= root.left)
            assertTrue("$label is clipped on the end edge: $bounds vs $root", bounds.right <= root.right)
        }
    }

    @Test
    fun copyPayloadHandlesCombiningCharactersAndReversedRangesWithoutNormalization() {
        val text = "A é | ب | 👩🏽‍💻 | Z"
        val start = text.indexOf("ب")
        val end = text.indexOf(" | 👩")
        val payload = typedTextCopyPayload(
            TextFieldValue(text, selection = TextRange(end, start)),
        )

        assertEquals("ب", payload.text)
        assertEquals(TypedTextCopyMode.SELECTION, payload.mode)
        assertEquals(text, typedTextCopyPayload(TextFieldValue(text)).text)
    }

    @Test
    fun selectAllPreservesTextAndImeComposition() {
        val value = TextFieldValue(
            text = "compose مرحبا",
            selection = TextRange(2, 5),
            composition = TextRange(1, 5),
        )

        val selected = typedTextSelectAll(value)

        assertEquals(value.text, selected.text)
        assertEquals(value.composition, selected.composition)
        assertEquals(TextRange(0, value.text.length), selected.selection)
    }

    @Test
    fun textBlockDialogCancelDoesNotSaveDraft() {
        var dismisses = 0
        var saves = 0
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                TextBlockDialog(
                    initial = "original draft",
                    onDismiss = { dismisses++ },
                    onDelete = null,
                    onSave = { saves++ },
                )
            }
        }

        rule.onNodeWithText("Cancel").performClick()

        assertEquals(1, dismisses)
        assertEquals(0, saves)
    }

    @Test
    fun textBlockDialogSaveRetainsTrimAtSaveSemantics() {
        var saved: String? = null
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                TextBlockDialog(
                    initial = "  original draft\n  ",
                    onDismiss = {},
                    onDelete = null,
                    onSave = { saved = it },
                )
            }
        }

        rule.onNodeWithText("Save").performClick()

        assertEquals("original draft", saved)
    }
}
