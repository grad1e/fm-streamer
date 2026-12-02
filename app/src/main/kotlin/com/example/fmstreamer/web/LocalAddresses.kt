package com.example.fmstreamer.web

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress

/** 127.0.0.1: where the in-app Tailscale node passes its requests to the web server. */
val LOOPBACK: InetAddress = InetAddress.getByName("127.0.0.1")

/**
 * The phone's IPv4 addresses on Wi-Fi: where the page is on the home network, and where the web
 * server listens besides [LOOPBACK]. Never mobile data, and never a VPN, so the page isn't
 * exposed on the mobile network.
 */
fun wifiAddresses(context: Context, except: Network? = null): List<Inet4Address> = runCatching {
  val cm = context.getSystemService(ConnectivityManager::class.java)
  @Suppress("DEPRECATION") // allNetworks: the one-shot way to list them; the callbacks are in PhoneNetwork
  cm.allNetworks
    .filter { n ->
      n != except && cm.getNetworkCapabilities(n)?.let {
        it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
      } == true
    }
    .flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }
    .mapNotNull { it.address as? Inet4Address }
    .distinct()
}.getOrDefault(emptyList())
