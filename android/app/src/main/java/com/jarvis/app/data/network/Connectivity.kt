package com.jarvis.app.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Whether the device currently has a usable network transport. Behind an
 * interface so ViewModels/repositories can be tested with a fake, and so the
 * Offline vs Unreachable distinction is decided before a doomed HTTP call.
 */
fun interface Connectivity {
    fun isOnline(): Boolean
}

class AndroidConnectivity(private val context: Context) : Connectivity {
    /**
     * One pre-flight check, deliberately not more. Requires VALIDATED as well as
     * INTERNET, so a network that advertises internet but can't actually reach it
     * counts as offline.
     *
     * Known limitation, accepted rather than worked around: with an always-on VPN
     * (e.g. Tailscale on the dev phone) the tun interface is the default network
     * and keeps reporting INTERNET & VALIDATED even once the underlying Wi-Fi/data
     * is gone. On such a device a true offline state surfaces as Unreachable
     * instead of Offline. That is the VPN's view of the world, not something the
     * app should stack probes and retries to second-guess.
     */
    override fun isOnline(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
