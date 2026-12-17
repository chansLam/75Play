// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.connect

import android.content.Context
import android.net.wifi.WifiConfiguration
import com.shihab.diplay.network.applicationWifiManager
import com.shihab.diplay.ActiveSessionLog
import com.shihab.diplay.AsyncDiagnosticLog
import com.shihab.diplay.network.CarHotspotEnable
import com.shihab.diplay.network.CarHotspotStatus
import com.shihab.diplay.ui.WifiEntry

/** KitKat station Wi-Fi. Radio changes and authentication run on worker threads. */
internal class ShellWifiClient(context: Context) {
    private val applicationContext = context.applicationContext
    private val wifiManager = context.applicationWifiManager()

    fun isWifiEnabled(): Boolean =
        wifiManager?.isWifiEnabled == true

    fun enableWifi(): Boolean {
        val wifi = wifiManager ?: return false
        val log = StringBuilder("EnableWifi: ")
        // WiFi and the car hotspot are mutually exclusive on API19 head units. Unknown AP
        // state still turns SoftAP off: treating it as off leaves the radio on the hotspot.
        if (CarHotspotStatus.isEnabled(applicationContext) != false) {
            CarHotspotEnable.disable(applicationContext, restoreStationWifi = false)
            log.append("hotspotClosed; ")
        }
        val set = runCatching { wifi.setWifiEnabled(true) }
            .onFailure { log.append("exception=${it.javaClass.simpleName}; ") }
            .getOrDefault(false)
        log.append("setWifiEnabled=$set; ")
        // setWifiEnabled only kicks off an async bring-up; poll briefly until the radio reports on.
        var enabled = isWifiEnabled()
        var waited = 0
        while (!enabled && waited < 2000) {
            Thread.sleep(200)
            waited += 200
            enabled = isWifiEnabled()
        }
        log.append("nowEnabled=$enabled after=${waited}ms ")
        AsyncDiagnosticLog.append(ActiveSessionLog.current, log.toString())
        return enabled
    }

    fun requestWifiScan() {
        val wifi = wifiManager ?: return
        runCatching { wifi.startScan() }
    }

    @android.annotation.SuppressLint("MissingPermission") // KitKat grants the manifest permissions at install time.
    fun readWifiEntries(): List<WifiEntry> {
        val wifi = wifiManager ?: return emptyList()
        return runCatching {
            wifi.scanResults
                .map { r ->
                    val caps = r.capabilities.orEmpty()
                    WifiEntry(
                        ssid = r.SSID ?: "",
                        secured = "WPA" in caps || "WEP" in caps || "PSK" in caps ||
                            "SAE" in caps || "EAP" in caps,
                        signalLevel = r.level,
                    )
                }
                .filter { it.ssid.isNotBlank() }
                .distinctBy { it.ssid }
                .sortedByDescending { it.signalLevel }
        }.getOrDefault(emptyList())
    }

    @android.annotation.SuppressLint("MissingPermission") // KitKat grants the manifest permissions at install time.
    @Synchronized
    fun connectToWifi(ssid: String, passphrase: String, current: () -> Boolean): Boolean {
        if (!current()) return false
        val wifi = wifiManager ?: return false
        val log = StringBuilder("WifiConnect: wifiEnabled=${runCatching { wifi.isWifiEnabled }.getOrDefault(false)} ")
        // The Wi-Fi radio must be on before adding/enabling a network: with the radio off,
        // addNetwork/enableNetwork fail and the connect is reported as failed straight away
        // (LAN shows "0x" / no IP). Turn it on first (this also closes the car hotspot, which
        // shares the radio with LAN).
        if (!runCatching { wifi.isWifiEnabled }.getOrDefault(false)) {
            if (!enableWifi()) {
                log.append("enableWifiRadio=failed ")
                AsyncDiagnosticLog.append(ActiveSessionLog.current, log.append("final=false").toString())
                return false
            }
            log.append("radioWasOff=turnedOn ")
        }
        if (!current()) return false
        // Try add/update in place. Removing a saved network first loses it if both calls fail.
        // Escape backslash / quote in the passphrase so WPA parsing cannot choke (quirk #58).
        val escPass = passphrase.replace("\\", "\\\\").replace("\"", "\\\"")
        val config = WifiConfiguration().apply {
            SSID = "\"$ssid\""
            if (escPass.isBlank()) {
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            } else {
                preSharedKey = "\"$escPass\""
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
            }
            // 部分车机 ROM 缺默认 cipher 时 enableNetwork 成功但握手失败。
            allowedProtocols.set(WifiConfiguration.Protocol.RSN)
            allowedProtocols.set(WifiConfiguration.Protocol.WPA)
            allowedPairwiseCiphers.set(WifiConfiguration.PairwiseCipher.CCMP)
            allowedPairwiseCiphers.set(WifiConfiguration.PairwiseCipher.TKIP)
            allowedGroupCiphers.set(WifiConfiguration.GroupCipher.CCMP)
            allowedGroupCiphers.set(WifiConfiguration.GroupCipher.TKIP)
            allowedGroupCiphers.set(WifiConfiguration.GroupCipher.WEP40)
            allowedGroupCiphers.set(WifiConfiguration.GroupCipher.WEP104)
            status = WifiConfiguration.Status.ENABLED
        }
        var netId = runCatching { wifi.addNetwork(config) }
            .onFailure { log.append("addNetException=${it.javaClass.simpleName}; ") }
            .getOrDefault(-2)
        log.append("addNetId=$netId ")
        // addNetwork can still return -1 (already configured / ROM quirk). Fall back
        // to updating the existing network in place instead of failing straight away.
        if (!current()) return false
        if (netId < 0) {
            val existing = runCatching {
                wifi.configuredNetworks?.firstOrNull {
                    it.SSID?.trim('"') == ssid
                }
            }.getOrNull()
            if (existing != null) {
                config.networkId = existing.networkId
                netId = runCatching { wifi.updateNetwork(config) }
                    .onFailure { log.append("updateException=${it.javaClass.simpleName}; ") }
                    .getOrDefault(-1)
                log.append("updateNetId=$netId ")
            }
        }
        if (netId < 0) {
            AsyncDiagnosticLog.append(ActiveSessionLog.current, log.append("final=false").toString())
            return false
        }
        if (!current()) return false
        // 已连其它热点时，仅 enableNetwork 往往切不过去（华为等 ROM）；先 disconnect 再 reconnect。
        val previous = runCatching { wifi.connectionInfo }.getOrNull()
        val previousId = previous?.networkId?.takeIf { it >= 0 && it != netId }
        val previousSsid = previous?.ssid?.trim('"').orEmpty()
        val switching = previousId != null || (previousSsid.isNotBlank() &&
            previousSsid != "<unknown ssid>" && previousSsid != ssid)
        fun selectTarget() {
            val enabled = runCatching { wifi.enableNetwork(netId, true) }.getOrDefault(false)
            log.append("enable=$enabled ")
            if (current()) runCatching { wifi.reconnect() }
        }
        val authenticated = switchWifiNetwork(
            switching, current,
            disconnect = { runCatching { wifi.disconnect() } },
            restore = {
                // Leave a different network selected by the system or another app alone.
                val active = runCatching { wifi.connectionInfo?.networkId }.getOrNull() ?: -1
                if ((active < 0 || active == netId || active == previousId) && isWifiEnabled()) {
                    if (previousId != null) runCatching { wifi.enableNetwork(previousId, true) }
                    runCatching { wifi.reconnect() }
                }
            },
        ) {
            selectTarget()
            awaitWifiAuthentication(current, retry = ::selectTarget) {
                val info = runCatching { wifi.connectionInfo }.getOrNull()
                val state = info?.supplicantState
                log.append("st=$state; ")
                info?.ssid?.trim('"') == ssid && state == android.net.wifi.SupplicantState.COMPLETED
            }
        }
        // KitKat may renumber saved networks. Keep the rollback ID valid until authentication.
        if (authenticated) runCatching { wifi.saveConfiguration() }
        log.append("authenticated=$authenticated ")
        AsyncDiagnosticLog.append(ActiveSessionLog.current, log.append("final=$authenticated").toString())
        return authenticated
    }

    fun currentWifiSsid(): String = runCatching {
        val wifi = wifiManager ?: return@runCatching ""
        wifi.connectionInfo?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
            .orEmpty()
    }.getOrDefault("")
}

internal fun switchWifiNetwork(
    switching: Boolean,
    current: () -> Boolean,
    disconnect: () -> Unit,
    restore: () -> Unit,
    settle: () -> Unit = { Thread.sleep(400L) },
    authenticate: () -> Boolean,
): Boolean {
    if (!current()) return false
    var committed = false
    try {
        if (switching) {
            disconnect()
            settle()
        }
        committed = current() && authenticate() && current()
        return committed
    } finally {
        if (switching && !committed) restore()
    }
}

internal fun awaitWifiAuthentication(
    current: () -> Boolean,
    retry: () -> Unit,
    pause: () -> Unit = { Thread.sleep(750L) },
    authenticated: () -> Boolean,
): Boolean {
    repeat(24) { index ->
        if (!current()) return false
        pause()
        if (!current()) return false
        if (authenticated()) return true
        if (index == 8 || index == 16) retry()
    }
    return false
}
