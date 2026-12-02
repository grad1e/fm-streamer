package com.example.fmstreamer.radio

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.fmstreamer.web.wifiAddresses
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import java.net.Inet4Address

/** Which network the phone is using for the internet. */
class PhoneNetwork(private val context: Context) {
  private val cm = context.getSystemService(ConnectivityManager::class.java)

  /**
   * True while the phone's internet goes over mobile data (Wi-Fi off or out of range), now and on
   * every change. The stream then drops to a lower bitrate, because the phone's 4G upload can't
   * carry the full one steadily through Tailscale.
   */
  fun mobileData(): Flow<Boolean> = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
      override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
        trySend(caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
      }
      // No onLost: losing the default network for a moment (Wi-Fi down, 4G not up yet) isn't
      // "Wi-Fi". Keep the last answer until the next default network reports itself, or the
      // stream would switch format twice and cut every listener off twice.
    }
    trySend(cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true)
    cm.registerDefaultNetworkCallback(callback)
    awaitClose { cm.unregisterNetworkCallback(callback) }
  }.distinctUntilChanged().flowOn(Dispatchers.IO) // binder calls

  /** The phone's IPv4 addresses on Wi-Fi, now and on every change; empty while Wi-Fi is off. */
  fun wifiAddresses(): Flow<List<Inet4Address>> = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) { trySend(wifiAddresses(context)) }
      override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) { trySend(wifiAddresses(context)) }
      // the lost network may still be listed for a moment, so leave it out
      override fun onLost(network: Network) { trySend(wifiAddresses(context, except = network)) }
    }
    trySend(wifiAddresses(context))
    // the default request excludes VPNs
    cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback)
    awaitClose { cm.unregisterNetworkCallback(callback) }
  }.distinctUntilChanged().flowOn(Dispatchers.IO) // binder calls
}
