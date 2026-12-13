package com.r105opencompanion.app.link

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.CompanionDeviceManager
import android.companion.WifiDeviceFilter
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.wifi.ScanResult
import android.os.Build
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.osc.R105Protocol
import java.util.regex.Pattern

/**
 * Android CompanionDeviceManager pairing for `LGR105_` Wi-Fi APs.
 * Adapted from simoneluconi/Revive360 (GPL-3.0).
 */
object CompanionWifi {
    data class Found(val ssid: String?, val bssid: String?)

    fun associate(context: Context, onConfirm: (IntentSender) -> Unit, onFailure: (String) -> Unit) {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java)
        val filter = WifiDeviceFilter.Builder()
            .setNamePattern(Pattern.compile("^" + Pattern.quote(R105Protocol.SSID_PREFIX) + ".*"))
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(false)
            .build()
        EventLog.log("Wi-Fi: 啟動系統搜尋 LGR105_ 熱點")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.associate(
                request,
                context.mainExecutor,
                object : CompanionDeviceManager.Callback() {
                    override fun onAssociationPending(intentSender: IntentSender) = onConfirm(intentSender)
                    override fun onAssociationCreated(associationInfo: AssociationInfo) {
                        EventLog.log("Wi-Fi: 系統裝置關聯建立完成")
                    }
                    override fun onFailure(error: CharSequence?) = onFailure(error?.toString() ?: "搜尋取消或逾時")
                },
            )
        } else {
            @Suppress("DEPRECATION")
            cdm.associate(
                request,
                object : CompanionDeviceManager.Callback() {
                    @Deprecated("Deprecated in API 33")
                    override fun onDeviceFound(intentSender: IntentSender) = onConfirm(intentSender)
                    override fun onFailure(error: CharSequence?) = onFailure(error?.toString() ?: "搜尋取消或逾時")
                },
                null,
            )
        }
    }

    fun found(data: Intent?): Found? {
        data ?: return null
        val scan: ScanResult? = scanResult(data)
        if (scan != null) {
            @Suppress("DEPRECATION")
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                scan.wifiSsid?.toString()?.removeSurrounding("\"")
            } else {
                scan.SSID
            }
            return Found(ssid?.takeIf { it.isNotEmpty() }, scan.BSSID?.lowercase())
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val info = data.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
            if (info != null) {
                val name = info.displayName?.toString()?.takeIf { it.startsWith(R105Protocol.SSID_PREFIX) }
                return Found(name, info.deviceMacAddress?.toString()?.lowercase())
            }
        }
        return null
    }

    private fun scanResult(data: Intent): ScanResult? {
        if (Build.VERSION.SDK_INT >= 34) {
            data.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
                ?.associatedDevice?.wifiDevice?.let { return it }
        }
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            data.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE, ScanResult::class.java)
        } else {
            data.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE)
        }
    }
}
