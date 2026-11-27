package com.jarvis.app.domain

/**
 * Client-side format check for the manually-entered server URL, before any
 * network request. Pure and JVM-testable.
 *
 * Accepts http:// as well as https:// — the dev loop reaches the backend over
 * `adb reverse` at http://localhost, and cleartext is confined to that host by a
 * debug-only network-security-config. The onboarding copy still guides toward
 * "starting with https://", shown only when neither scheme is present.
 */
object UrlValidator {
    sealed interface Result {
        data class Valid(val normalized: String) : Result
        data object Invalid : Result
    }

    fun validate(raw: String): Result {
        val s = raw.trim()
        val scheme = when {
            s.startsWith("https://", ignoreCase = true) -> "https://"
            s.startsWith("http://", ignoreCase = true) -> "http://"
            else -> return Result.Invalid
        }
        val afterScheme = s.substring(scheme.length)
        val host = afterScheme.substringBefore('/').substringBefore('?')
        if (host.isBlank() || host.any { it.isWhitespace() }) return Result.Invalid
        return Result.Valid(s.trimEnd('/'))
    }
}
