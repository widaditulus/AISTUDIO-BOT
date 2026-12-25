package com.example.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Real-time Android network connectivity monitor using ConnectivityManager.NetworkCallback.
 * Tracks active networks capable of internet transport so the bot automatically pauses
 * HTTP requests when offline and immediately resumes trading loops once internet returns.
 */
class NetworkConnectivityMonitor(context: Context) {

  private val connectivityManager =
    context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

  private val activeInternetNetworks = ConcurrentHashMap.newKeySet<Network>()
  private val _isConnected = MutableStateFlow(checkCurrentConnectivity())
  val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

  private var registeredCallback: ConnectivityManager.NetworkCallback? = null

  init {
    registerCallback()
  }

  private fun isValidatedInternetCapabilities(caps: NetworkCapabilities?): Boolean {
    if (caps == null) return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
      caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
      (
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
          caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
          caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
          caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        )
  }

  private fun checkCurrentConnectivity(): Boolean {
    val cm = connectivityManager ?: return true
    val active = cm.activeNetwork ?: return false
    return isValidatedInternetCapabilities(cm.getNetworkCapabilities(active))
  }

  private fun registerCallback() {
    val cm = connectivityManager ?: return
    val request = NetworkRequest.Builder()
      .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
      .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
      .build()
    val callback = object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) {
        val valid = isValidatedInternetCapabilities(cm.getNetworkCapabilities(network))
        if (valid) {
          activeInternetNetworks.add(network)
        } else {
          activeInternetNetworks.remove(network)
        }
        _isConnected.value = activeInternetNetworks.isNotEmpty() || checkCurrentConnectivity()
      }

      override fun onCapabilitiesChanged(
        network: Network,
        networkCapabilities: NetworkCapabilities,
      ) {
        if (isValidatedInternetCapabilities(networkCapabilities)) {
          activeInternetNetworks.add(network)
        } else {
          activeInternetNetworks.remove(network)
        }
        _isConnected.value = activeInternetNetworks.isNotEmpty() || checkCurrentConnectivity()
      }

      override fun onLost(network: Network) {
        activeInternetNetworks.remove(network)
        _isConnected.value = activeInternetNetworks.isNotEmpty() || checkCurrentConnectivity()
      }

      override fun onUnavailable() {
        _isConnected.value = activeInternetNetworks.isNotEmpty() || checkCurrentConnectivity()
      }
    }
    runCatching {
      cm.registerNetworkCallback(request, callback)
      registeredCallback = callback
    }
  }

  fun refreshNow(): Boolean {
    val nowOnline = activeInternetNetworks.isNotEmpty() || checkCurrentConnectivity()
    _isConnected.value = nowOnline
    return nowOnline
  }

  fun unregister() {
    val cb = registeredCallback ?: return
    runCatching {
      connectivityManager?.unregisterNetworkCallback(cb)
    }
    registeredCallback = null
  }
}
