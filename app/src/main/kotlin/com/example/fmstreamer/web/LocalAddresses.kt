package com.example.fmstreamer.web

import java.net.Inet4Address
import java.net.NetworkInterface

/** IPv4 addresses of this phone (Wi-Fi, Tailscale), to show where the page is. */
fun localAddresses(): List<String> = runCatching {
  NetworkInterface.getNetworkInterfaces().toList()
    .filter { it.isUp && !it.isLoopback }
    .flatMap { it.inetAddresses.toList() }
    .filterIsInstance<Inet4Address>()
    .mapNotNull { it.hostAddress }
}.getOrDefault(emptyList())
