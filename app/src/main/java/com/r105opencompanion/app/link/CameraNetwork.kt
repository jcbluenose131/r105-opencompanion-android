package com.r105opencompanion.app.link

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.MacAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.PatternMatcher
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.osc.R105Protocol
import java.net.Inet4Address

/**
 * Manages the Android local-only Wi-Fi link to LG-R105 (192.168.43.1:6624) without dropping 5G
 * mobile data, plus lookup for manually connected Wi-Fi networks.
 * Adapted from simoneluconi/Revive360 (GPL-3.0).
 */
class CameraNetwork(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    var activeNetwork: Network? = null
        private set

    interface Listener {
        fun onAvailable(network: Network, host: String)
        fun onLost()
        fun onUnavailable()
    }

    fun requestSoftAp(ssid: String?, bssid: String?, passphrase: String, listener: Listener) {
        release()
        val specifier = WifiNetworkSpecifier.Builder().apply {
            val trimmed = ssid?.trim()?.removeSurrounding("\"").orEmpty()
            if (trimmed.isNotEmpty()) {
                setSsid(trimmed)
            } else {
                setSsidPattern(PatternMatcher(R105Protocol.SSID_PREFIX, PatternMatcher.PATTERN_PREFIX))
            }
            if (!bssid.isNullOrBlank()) {
                runCatching { setBssid(MacAddress.fromString(bssid)) }
            }
            if (passphrase.isNotEmpty()) {
                setWpa2Passphrase(passphrase)
            }
        }.build()

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            private var announced: Network? = null

            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                if (announced == network) return
                announced = network
                activeNetwork = network
                val host = cameraHost(properties)
                EventLog.log("Wi-Fi: 已綁定相機專用網段 (${properties.interfaceName}), host=$host")
                listener.onAvailable(network, host)
            }

            override fun onLost(network: Network) {
                EventLog.log("Wi-Fi: 相機 Wi-Fi 中斷")
                announced = null
                if (activeNetwork == network) activeNetwork = null
                listener.onLost()
            }

            override fun onUnavailable() {
                EventLog.log("Wi-Fi: 找不到 LGR105 熱點或使用者取消授權")
                activeNetwork = null
                listener.onUnavailable()
            }
        }
        callback = cb
        EventLog.log("Wi-Fi: 向系統請求連線至 ${ssid ?: "${R105Protocol.SSID_PREFIX}*"}")
        connectivity.requestNetwork(request, cb)
    }

    /** Finds an existing Wi-Fi Network when the user connected manually in Android Wi-Fi Settings. */
    @Suppress("DEPRECATION")
    fun findExistingWifiNetwork(): Network? {
        for (net in connectivity.allNetworks) {
            val caps = connectivity.getNetworkCapabilities(net) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                activeNetwork = net
                return net
            }
        }
        return null
    }

    fun release() {
        callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        callback = null
        activeNetwork = null
    }

    private fun cameraHost(properties: LinkProperties): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            properties.dhcpServerAddress?.hostAddress?.takeIf { it != "0.0.0.0" }?.let { return it }
        }
        properties.routes.firstOrNull { it.hasGateway() && it.gateway is Inet4Address }
            ?.gateway?.hostAddress?.takeIf { it != "0.0.0.0" }?.let { return it }
        return R105Protocol.DEFAULT_HOST
    }
}
