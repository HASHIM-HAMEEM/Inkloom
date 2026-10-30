package com.hashim.notepad.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthCallbackPolicyTest {
    @Test
    fun validEmailConfirmationFragmentIsDecodedAndAccepted() {
        val result = AuthCallbackPolicy.parseFragment(
            "access_token=access%2Btoken&refresh_token=refresh-token&expires_in=3600&type=signup",
        )

        val decision = result as AuthCallbackDecision.Confirm
        assertEquals("access+token", decision.session.accessToken)
        assertEquals("refresh-token", decision.session.refreshToken)
        assertEquals(3_600L, decision.session.expiresIn)
    }

    @Test
    fun duplicateTokenErrorAndExpiryParametersAreRejected() {
        listOf(
            "access_token=a&access_token=b&refresh_token=r",
            "access_token=a&refresh_token=r&refresh_token=s",
            "access_token=a&refresh_token=r&expires_in=1&expires_in=2",
            "error=denied&error=other",
        ).forEach { fragment ->
            assertTrue("Expected rejection for $fragment", AuthCallbackPolicy.parseFragment(fragment) is AuthCallbackDecision.Reject)
        }
    }

    @Test
    fun malformedFragmentsAndInvalidExpiriesAreRejected() {
        listOf(
            "access_token=a&refresh_token=r&broken",
            "access_token=a&refresh_token=r&",
            "access_token=%ZZ&refresh_token=r",
            "access_token=a&refresh_token=r&expires_in=not-a-number",
            "access_token=a&refresh_token=r&expires_in=0",
            "access_token=a&refresh_token=r&expires_in=-1",
            "access_token=a&refresh_token=r&expires_in=${AuthCallbackPolicy.MAX_EXPIRES_IN_SECONDS + 1}",
        ).forEach { fragment ->
            assertTrue("Expected rejection for $fragment", AuthCallbackPolicy.parseFragment(fragment) is AuthCallbackDecision.Reject)
        }
    }

    @Test
    fun missingSessionDetailsAndMalformedErrorsAreRejected() {
        assertTrue(AuthCallbackPolicy.parseFragment("access_token=a") is AuthCallbackDecision.Reject)
        assertTrue(AuthCallbackPolicy.parseFragment("refresh_token=r") is AuthCallbackDecision.Reject)
        assertTrue(AuthCallbackPolicy.parseFragment("error=") is AuthCallbackDecision.Reject)
        assertTrue(AuthCallbackPolicy.parseFragment("error_description=") is AuthCallbackDecision.Reject)
    }
}
