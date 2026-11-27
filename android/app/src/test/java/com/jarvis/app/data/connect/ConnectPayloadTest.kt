package com.jarvis.app.data.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectPayloadTest {

    @Test
    fun `parses a base_url payload`() {
        val parsed = ConnectPayload.parse("jarvisapp://connect?base_url=https://jarvis.example.com")
        assertEquals("https://jarvis.example.com", parsed?.baseUrl)
    }

    @Test
    fun `a percent-encoded base_url is decoded`() {
        val parsed = ConnectPayload.parse(
            "jarvisapp://connect?base_url=https%3A%2F%2Fjarvis.example.com",
        )
        assertEquals("https://jarvis.example.com", parsed?.baseUrl)
    }

    @Test
    fun `unknown query params are ignored`() {
        val parsed = ConnectPayload.parse(
            "jarvisapp://connect?base_url=https://x.example.com&future_flag=1",
        )
        assertEquals("https://x.example.com", parsed?.baseUrl)
    }

    @Test
    fun `a non-connect URI is null`() {
        assertNull(ConnectPayload.parse("https://jarvis.example.com"))
        assertNull(ConnectPayload.parse("jarvisapp://chat?x=1"))
    }

    @Test
    fun `a missing or blank base_url is null`() {
        assertNull(ConnectPayload.parse("jarvisapp://connect?future_flag=1"))
        assertNull(ConnectPayload.parse("jarvisapp://connect?base_url="))
    }
}
