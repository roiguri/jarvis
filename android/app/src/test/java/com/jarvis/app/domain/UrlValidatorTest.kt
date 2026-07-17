package com.jarvis.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlValidatorTest {

    private fun valid(raw: String) = UrlValidator.validate(raw) as? UrlValidator.Result.Valid

    @Test
    fun `an https url is valid and trimmed`() {
        assertEquals("https://jarvis.home.lan", valid("  https://jarvis.home.lan/  ")?.normalized)
    }

    @Test
    fun `http localhost is accepted for the dev loop`() {
        assertEquals("http://localhost:8080", valid("http://localhost:8080")?.normalized)
    }

    @Test
    fun `no scheme is invalid`() {
        assertTrue(UrlValidator.validate("jarvis.home.lan") is UrlValidator.Result.Invalid)
    }

    @Test
    fun `spaces in the address are invalid`() {
        assertTrue(UrlValidator.validate("jarvis home lan") is UrlValidator.Result.Invalid)
    }

    @Test
    fun `a scheme with no host is invalid`() {
        assertTrue(UrlValidator.validate("https://") is UrlValidator.Result.Invalid)
        assertTrue(UrlValidator.validate("https:///path") is UrlValidator.Result.Invalid)
    }

    @Test
    fun `a path and query after the host are allowed`() {
        assertEquals(
            "https://jarvis.home.lan/base",
            valid("https://jarvis.home.lan/base")?.normalized,
        )
    }
}
