package com.hashim.notepad

import android.net.Uri
import com.hashim.notepad.ui.AuthCallbackDecision
import com.hashim.notepad.ui.AuthCallbackPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AuthCallbackHostTest {
    @Test
    fun mainActivityOnlyClassifiesTheExactEmailCallbackTarget() {
        val callback = Uri.parse("notepad://auth-callback#access_token=a&refresh_token=r&expires_in=3600")
        assertEquals(callback, authCallbackFrom(callback))
        assertNull(authCallbackFrom(Uri.parse("notepad://auth-callback.evil#access_token=a&refresh_token=r")))
        assertNull(authCallbackFrom(Uri.parse("https://auth-callback#access_token=a&refresh_token=r")))
        assertNull(authCallbackFrom(Uri.parse("notepad://auth-callback.example#access_token=a&refresh_token=r")))
    }

    @Test
    fun queryFormErrorsAreRejectedWithoutTurningIntoAConfirmationSession() {
        val result = AuthCallbackPolicy.parse(
            Uri.parse("notepad://auth-callback?error=access_denied&error_description=Link+expired"),
        )

        assertTrue(result is AuthCallbackDecision.Reject)
        assertTrue((result as AuthCallbackDecision.Reject).message.contains("Link expired"))
    }

    @Test
    fun tokenBearingPayloadRemainsFragmentOnly() {
        val result = AuthCallbackPolicy.parse(
            Uri.parse("notepad://auth-callback?access_token=query-token&refresh_token=query-refresh"),
        )

        assertTrue(result is AuthCallbackDecision.Reject)
    }
}
