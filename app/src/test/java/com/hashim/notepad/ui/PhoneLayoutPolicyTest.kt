package com.hashim.notepad.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class PhoneLayoutPolicyTest {
    @Test
    fun onlyWindowsBelow600dpArePhones() {
        assertTrue(isPhoneWindow(320))
        assertTrue(isPhoneWindow(411))
        assertTrue(isPhoneWindow(599))
        assertFalse(isPhoneWindow(600))
        assertFalse(isPhoneWindow(720))
        assertFalse(isPhoneWindow(839))
    }

    @Test
    fun compactActionsStackAtSmallPhoneOrLargeFont() {
        assertTrue(stackPhoneActions(320, 1f))
        assertTrue(stackPhoneActions(360, 1f))
        assertTrue(stackPhoneActions(411, 1.3f))
        assertFalse(stackPhoneActions(411, 1f))
        assertFalse(stackPhoneActions(600, 2f))
    }

    @Test
    fun compactEditorLineBudgetDoesNotChangeMediumOrTablet() {
        assertEquals(6, phoneTextEditorMaxLines(320, 1f))
        assertEquals(6, phoneTextEditorMaxLines(411, 1.5f))
        assertEquals(8, phoneTextEditorMaxLines(411, 1f))
        assertEquals(8, phoneTextEditorMaxLines(720, 2f))
    }
}
