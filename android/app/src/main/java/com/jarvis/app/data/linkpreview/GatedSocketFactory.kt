package com.jarvis.app.data.linkpreview

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * Refuses, at connect time, any address [allowed] rejects — before a single byte is sent.
 *
 * The gate sits at the socket rather than in DNS because every route to a connection passes
 * through here: a hostname, an IP literal (which OkHttp never resolves, so a DNS filter would
 * never see it), and each hop of a redirect alike.
 */
internal class GatedSocketFactory(private val allowed: (InetAddress) -> Boolean) : SocketFactory() {

    override fun createSocket(): Socket = GatedSocket(allowed)

    // OkHttp only ever calls the no-argument form and connects the socket itself; the
    // connecting overloads are refused rather than left as an ungated way in.
    override fun createSocket(host: String?, port: Int): Socket = refuse()
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = refuse()
    override fun createSocket(host: InetAddress?, port: Int): Socket = refuse()
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = refuse()

    private fun refuse(): Nothing = throw IOException("link preview sockets connect through connect() only")

    private class GatedSocket(private val allowed: (InetAddress) -> Boolean) : Socket() {
        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            val address = (endpoint as? InetSocketAddress)?.address
            if (address == null || !allowed(address)) {
                throw IOException("link preview refused a non-public address")
            }
            super.connect(endpoint, timeout)
        }
    }
}
