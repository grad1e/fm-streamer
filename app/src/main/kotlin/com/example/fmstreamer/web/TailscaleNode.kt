package com.example.fmstreamer.web

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import com.example.fmstreamer.data.EventLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.grad1e.fmstreamer.ts.tsbridge.Tsbridge
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.NetworkInterface

/** The state of the app's own Tailscale node. */
data class TailnetStatus(
  /** Tailscale's backend state: "Stopped", "Starting", "NeedsLogin", "NeedsMachineAuth", "Running"… */
  val state: String = "Stopped",
  /** The node's name in the tailnet, such as "fm-radio.example.ts.net". */
  val dnsName: String? = null,
  /** The node's IPv4 address in the tailnet: a reverse proxy in the tailnet points at http://<ip>/. */
  val ip: String? = null,
  /** The Tailscale account the phone is signed in with. */
  val account: String? = null,
) {
  val signedIn: Boolean get() = state == "Running"
  /** The node is up and can start a sign-in or sign out. */
  val reachable: Boolean get() = state != "Stopped" && state != "Starting"
}

/**
 * Runs a Tailscale node inside the app (the Go library in `tsbridge/`) and serves the web page
 * to the owner's tailnet on http://<tailnet-ip>/, over Wi-Fi or 4G, so a reverse proxy in the
 * tailnet can reach it when the home Wi-Fi is down. The node uses its own network stack: no VPN
 * permission, and it doesn't use Android's one VPN slot.
 */
class TailscaleNode(private val context: Context, private val log: EventLog) {
  private val _status = MutableStateFlow(TailnetStatus())
  val status: StateFlow<TailnetStatus> = _status.asStateFlow()

  private val dir = File(context.filesDir, "tailscale")

  /** Runs the node until cancelled, sending tailnet requests to the web page on [port]. */
  suspend fun run(port: StateFlow<Int>) = coroutineScope {
    withContext(Dispatchers.IO) {
      runCatching { Tsbridge.setInterfaces(interfacesJson()) } // before Start: the node lists them at once
      Tsbridge.start(dir.path, HOSTNAME, port.value.toLong())
    }
    log.add("Tailscale node started")
    try {
      launch { port.collectLatest { withContext(Dispatchers.IO) { Tsbridge.setTargetPort(it.toLong()) } } }
      launch { networkChanges().collect { withContext(Dispatchers.IO) { runCatching { Tsbridge.setInterfaces(interfacesJson()) } } } }
      var last = TailnetStatus()
      while (true) {
        val now = refresh()
        if (now.state != last.state) {
          log.add(
            when (now.state) {
              "Running" -> "Tailscale connected: ${now.ip}"
              "NeedsLogin" -> "Tailscale needs signing in"
              else -> "Tailscale: ${now.state}"
            },
          )
        }
        last = now
        delay(POLL_MS)
      }
    } finally {
      withContext(NonCancellable + Dispatchers.IO) { Tsbridge.stop() }
      _status.value = TailnetStatus()
    }
  }

  /** Starts a sign-in and returns the Tailscale page to open in a browser. */
  suspend fun signIn(): Result<String> = withContext(Dispatchers.IO) {
    runCatching { Tsbridge.signIn() }.also { refresh() }
  }

  /** Signs the phone out of the tailnet. Remote access stops until it signs in again. */
  suspend fun signOut(): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching { Tsbridge.signOut() }
      .onSuccess { log.add("Signed out of Tailscale") }
      .also { refresh() }
  }

  private suspend fun refresh(): TailnetStatus =
    withContext(Dispatchers.IO) { parse(Tsbridge.status()) }.also { _status.value = it }

  /** Fires when any network appears, goes, or changes its addresses (Wi-Fi off, 4G on…). */
  private fun networkChanges() = callbackFlow {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val callback = object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) { trySend(Unit) }
      override fun onLost(network: Network) { trySend(Unit) }
      override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) { trySend(Unit) }
      override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(Unit) }
    }
    cm.registerDefaultNetworkCallback(callback)
    awaitClose { cm.unregisterNetworkCallback(callback) }
  }.conflate()

  private fun parse(json: String): TailnetStatus = runCatching {
    val o = JSONObject(json)
    TailnetStatus(
      state = o.optString("state", "Stopped"),
      dnsName = o.optString("dnsName").ifEmpty { null },
      ip = o.optString("ip").ifEmpty { null },
      account = o.optString("account").ifEmpty { null },
    )
  }.getOrDefault(TailnetStatus())

  /**
   * The phone's network interfaces for the Go side. Android stops native code listing them
   * itself (since Android 11), so they come from Java, as in the official Tailscale app.
   */
  private fun interfacesJson(): String = JSONArray().apply {
    runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList()).forEach { nif ->
      put(
        JSONObject()
          .put("name", nif.name)
          .put("index", nif.index)
          .put("mtu", runCatching { nif.mtu }.getOrDefault(0))
          .put("up", runCatching { nif.isUp }.getOrDefault(false))
          .put("loopback", runCatching { nif.isLoopback }.getOrDefault(false))
          .put("pointToPoint", runCatching { nif.isPointToPoint }.getOrDefault(false))
          .put("multicast", runCatching { nif.supportsMulticast() }.getOrDefault(false))
          .put("addrs", JSONArray().apply {
            nif.interfaceAddresses.forEach { a ->
              val host = a.address?.hostAddress?.substringBefore('%') ?: return@forEach
              put("$host/${a.networkPrefixLength}")
            }
          }),
      )
    }
  }.toString()

  private companion object {
    /** The node's name in the tailnet. */
    const val HOSTNAME = "fm-radio"
    const val POLL_MS = 5_000L
  }
}
