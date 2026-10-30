package com.hashim.notepad.ui

import android.net.Uri
import java.net.URLDecoder

internal data class AuthCallbackSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: Long,
)

internal sealed interface AuthCallbackDecision {
    data class Confirm(val session: AuthCallbackSession) : AuthCallbackDecision
    data class Reject(val message: String) : AuthCallbackDecision
}

/**
 * Validates the only callback contract supported by the native client: Supabase email confirmation.
 * OAuth code/state/PKCE flows are intentionally not accepted here.
 */
internal object AuthCallbackPolicy {
    const val CALLBACK_SCHEME = "notepad"
    const val CALLBACK_HOST = "auth-callback"
    const val DEFAULT_EXPIRES_IN_SECONDS = 3_600L
    const val MIN_EXPIRES_IN_SECONDS = 1L
    const val MAX_EXPIRES_IN_SECONDS = 7L * 24L * 60L * 60L
    private const val MAX_ERROR_MESSAGE_LENGTH = 200

    fun isAuthCallback(uri: Uri?): Boolean =
        uri != null && uri.scheme == CALLBACK_SCHEME && uri.host == CALLBACK_HOST

    fun parse(uri: Uri): AuthCallbackDecision {
        if (!isAuthCallback(uri)) return AuthCallbackDecision.Reject("Unexpected confirmation link")

        val query = uri.encodedQuery
        if (!query.isNullOrEmpty()) {
            return when (val parsed = parseParameters(query)) {
                is ParameterParseResult.Invalid -> AuthCallbackDecision.Reject(parsed.message)
                is ParameterParseResult.Valid -> {
                    val error = callbackError(parsed.values)
                    if (error != null) {
                        AuthCallbackDecision.Reject(error)
                    } else {
                        AuthCallbackDecision.Reject("The confirmation link has unexpected query parameters")
                    }
                }
            }
        }
        return parseFragment(uri.encodedFragment.orEmpty())
    }

    /** Pure parser used by the host test suite; it performs no storage or network work. */
    fun parseFragment(fragment: String): AuthCallbackDecision {
        val parameters = when (val parsed = parseParameters(fragment)) {
            is ParameterParseResult.Invalid -> return AuthCallbackDecision.Reject(parsed.message)
            is ParameterParseResult.Valid -> parsed.values
        }
        callbackError(parameters)?.let { return AuthCallbackDecision.Reject(it) }

        val accessToken = parameters["access_token"]
        val refreshToken = parameters["refresh_token"]
        if (accessToken.isNullOrBlank() || refreshToken.isNullOrBlank()) {
            return AuthCallbackDecision.Reject("The confirmation link is missing session details")
        }
        if (accessToken.any(Char::isWhitespace) || refreshToken.any(Char::isWhitespace)) {
            return AuthCallbackDecision.Reject("The confirmation link has malformed session details")
        }

        val expiresIn = parameters["expires_in"]?.let { raw ->
            val parsed = raw.toLongOrNull()
                ?: return AuthCallbackDecision.Reject("The confirmation link has an invalid expiry")
            if (parsed !in MIN_EXPIRES_IN_SECONDS..MAX_EXPIRES_IN_SECONDS) {
                return AuthCallbackDecision.Reject("The confirmation link has an invalid expiry")
            }
            parsed
        } ?: DEFAULT_EXPIRES_IN_SECONDS

        parameters["expires_at"]?.let { raw ->
            val parsed = raw.toLongOrNull()
            if (parsed == null || parsed <= 0L) {
                return AuthCallbackDecision.Reject("The confirmation link has an invalid expiry")
            }
        }

        return AuthCallbackDecision.Confirm(AuthCallbackSession(accessToken, refreshToken, expiresIn))
    }

    private fun callbackError(parameters: Map<String, String>): String? {
        val error = parameters["error"]
        val description = parameters["error_description"]
        if (error == null && description == null) return null
        if (error.isNullOrBlank() && description.isNullOrBlank()) {
            return "The confirmation link has a malformed error"
        }
        val detail = (description ?: error).orEmpty().trim()
        if (detail.isEmpty()) return "The confirmation link has a malformed error"
        return detail.take(MAX_ERROR_MESSAGE_LENGTH)
    }

    private sealed interface ParameterParseResult {
        data class Valid(val values: Map<String, String>) : ParameterParseResult
        data class Invalid(val message: String) : ParameterParseResult
    }

    private fun parseParameters(raw: String): ParameterParseResult {
        if (raw.isEmpty()) return ParameterParseResult.Valid(emptyMap())
        val values = LinkedHashMap<String, String>()
        var start = 0
        while (true) {
            val end = raw.indexOf('&', start).let { if (it < 0) raw.length else it }
            val parameter = raw.substring(start, end)
            if (parameter.isEmpty()) {
                return ParameterParseResult.Invalid("The confirmation link has a malformed fragment")
            }
            val separator = parameter.indexOf('=')
            if (separator <= 0) {
                return ParameterParseResult.Invalid("The confirmation link has a malformed fragment")
            }
            val key = decode(parameter.substring(0, separator))
                ?: return ParameterParseResult.Invalid("The confirmation link has a malformed fragment")
            val value = decode(parameter.substring(separator + 1))
                ?: return ParameterParseResult.Invalid("The confirmation link has a malformed fragment")
            if (key.isBlank() || values.put(key, value) != null) {
                return ParameterParseResult.Invalid("The confirmation link has duplicate parameters")
            }
            if (end == raw.length) break
            start = end + 1
        }
        return ParameterParseResult.Valid(values)
    }

    private fun decode(raw: String): String? = runCatching {
        URLDecoder.decode(raw.replace("+", "%20"), Charsets.UTF_8.name())
    }.getOrNull()
}
