package com.jarvis.app.data.linkpreview

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Whether a link preview may connect to [address]: only a public internet address passes.
 *
 * The phone sits on the home network and the tailnet, so a link naming an inside address — by
 * IP, by a name that resolves inward, or through a redirect — would otherwise have the phone
 * fetch an internal service on a stranger's say-so. Refused: unspecified, loopback, link-local,
 * the private ranges, CGNAT (100.64/10, which holds the tailnet), multicast, IPv6 unique-local
 * (fc00::/7), and an IPv4-mapped IPv6 address whose IPv4 half is any of those.
 */
internal fun isPublicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress
    ) {
        return false
    }
    val bytes = address.address
    return when (address) {
        is Inet4Address -> isPublicIpv4(bytes)
        is Inet6Address -> isPublicIpv6(bytes)
        else -> false
    }
}

private fun isPublicIpv4(b: ByteArray): Boolean {
    val first = b[0].toInt() and 0xFF
    val second = b[1].toInt() and 0xFF
    return when {
        first == 0 -> false // "this network"
        first == 10 -> false
        first == 127 -> false
        first == 100 && second in 64..127 -> false // CGNAT, the tailnet's range
        first == 169 && second == 254 -> false
        first == 172 && second in 16..31 -> false
        first == 192 && second == 168 -> false
        first >= 224 -> false // multicast and reserved
        else -> true
    }
}

private fun isPublicIpv6(b: ByteArray): Boolean {
    val first = b[0].toInt() and 0xFF
    if (first and 0xFE == 0xFC) return false // fc00::/7 unique-local
    // ::ffff:a.b.c.d carries an IPv4 address and is judged as one.
    val mapped = (0..9).all { b[it].toInt() == 0 } &&
        (b[10].toInt() and 0xFF) == 0xFF && (b[11].toInt() and 0xFF) == 0xFF
    if (mapped) return isPublicIpv4(b.copyOfRange(12, 16))
    return true
}
