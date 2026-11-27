package com.jarvis.app.data.linkpreview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** [isPublicAddress]: every inside range is refused, and an ordinary public address passes. */
class PublicAddressTest {

    private fun addr(literal: String): InetAddress = InetAddress.getByName(literal)

    @Test
    fun `refuses every inside IPv4 range`() {
        for (literal in listOf(
            "0.0.0.0", "0.1.2.3", "127.0.0.1", "127.8.8.8", "10.0.0.1", "10.255.255.255",
            "172.16.0.1", "172.31.255.255", "192.168.1.1", "169.254.169.254",
            "100.64.0.1", "100.100.100.100", "100.127.255.255", "224.0.0.1", "255.255.255.255",
        )) {
            assertFalse(literal, isPublicAddress(addr(literal)))
        }
    }

    @Test
    fun `refuses every inside IPv6 range, IPv4-mapped included`() {
        for (literal in listOf(
            "::", "::1", "fe80::1", "fc00::1", "fd7a:115c:a1e0::1", "ff02::1",
            "::ffff:10.0.0.1", "::ffff:127.0.0.1", "::ffff:100.64.0.1",
        )) {
            assertFalse(literal, isPublicAddress(addr(literal)))
        }
    }

    @Test
    fun `passes public addresses, and the edges just outside each refused range`() {
        for (literal in listOf(
            "1.1.1.1", "8.8.8.8", "93.184.216.34", "100.63.255.255", "100.128.0.1",
            "172.15.255.255", "172.32.0.1", "192.167.1.1", "2606:4700:4700::1111", "::ffff:8.8.8.8",
        )) {
            assertTrue(literal, isPublicAddress(addr(literal)))
        }
    }
}
