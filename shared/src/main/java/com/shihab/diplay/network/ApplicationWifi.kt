// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.network

import android.content.Context
import android.net.wifi.WifiManager

/** KitKat's Wi-Fi service can retain the context used for the lookup. */
fun Context.applicationWifiManager(): WifiManager? =
    applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
