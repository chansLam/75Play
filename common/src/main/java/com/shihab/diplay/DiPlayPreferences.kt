// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay

import android.content.Context
import androidx.core.content.edit

internal enum class DefaultConnectionMode(val key: String) {
    LAST_USED("last_used"), WIRELESS("wireless");

    fun wireless(lastUsedWireless: Boolean): Boolean = when (this) {
        LAST_USED -> lastUsedWireless
        WIRELESS -> true
    }

    companion object {
        fun fromKey(key: String?): DefaultConnectionMode = entries.firstOrNull { it.key == key } ?: LAST_USED
    }
}

internal object DiPlayPreferences {
    private fun prefs(context: Context) = context.getSharedPreferences("diplay", Context.MODE_PRIVATE)
    fun phoneAddress(context: Context): String? = prefs(context).getString("phone_address", null)
    fun phoneName(context: Context): String = prefs(context).getString("phone_name", null) ?: "Your iPhone"
    fun savePhone(context: Context, address: String, name: String) {
        prefs(context).edit {
            putString("phone_address", address)
            putString("phone_name", name)
        }
    }
    fun defaultConnectionMode(context: Context) =
        DefaultConnectionMode.fromKey(prefs(context).getString("default_connection_mode", null))
    fun saveDefaultConnectionMode(context: Context, mode: DefaultConnectionMode) {
        prefs(context).edit { putString("default_connection_mode", mode.key) }
    }
    fun autoConnectWireless(context: Context) =
        defaultConnectionMode(context).wireless(AirPlayPersistence.loadWirelessEnabled(context))
    fun autoConnect(context: Context) = prefs(context).getBoolean("auto_connect", true)
    fun saveAutoConnect(context: Context, value: Boolean) {
        prefs(context).edit { putBoolean("auto_connect", value) }
    }
    fun temperatureBarEnabled(context: Context) = prefs(context).getBoolean("temp_bar_enabled", true)
    fun saveTemperatureBarEnabled(context: Context, value: Boolean) {
        prefs(context).edit { putBoolean("temp_bar_enabled", value) }
    }

    /** Home app grid + CarPlay app panel share this file (not the session prefs). */
    private fun homeApps(context: Context) =
        context.getSharedPreferences(HOME_APP_LIST, Context.MODE_PRIVATE)

    fun homeAppHidden(context: Context): Set<String> =
        homeApps(context).getString(KEY_HIDDEN_PACKAGES, "")?.split(",").orEmpty()
            .filter { it.isNotBlank() }.toSet()

    fun saveHomeAppHidden(context: Context, packages: Set<String>) {
        homeApps(context).edit { putString(KEY_HIDDEN_PACKAGES, packages.joinToString(",")) }
    }

    fun homeAppOrder(context: Context): List<String> =
        homeApps(context).getString(KEY_APP_ORDER, "")?.split(",").orEmpty()
            .filter { it.isNotBlank() }

    fun saveHomeAppOrder(context: Context, packages: List<String>) {
        homeApps(context).edit { putString(KEY_APP_ORDER, packages.joinToString(",")) }
    }

    /** The home grid and CarPlay panel must use the same visibility and stable package order. */
    fun shownApps(context: Context, apps: List<CarAppCatalog.App>): List<CarAppCatalog.App> {
        val hidden = homeAppHidden(context)
        val shown = apps.filterNot { it.packageName in hidden }
        val order = homeAppOrder(context)
        if (order.isEmpty()) return shown
        val index = order.withIndex().associate { (i, pkg) -> pkg to i }
        return shown.sortedBy { index[it.packageName] ?: Int.MAX_VALUE }
    }

    fun wallpaperMode(context: Context): String? = prefs(context).getString("wallpaper_mode", null)
    fun saveWallpaperMode(context: Context, key: String) {
        prefs(context).edit { putString("wallpaper_mode", key) }
    }
    fun wallpaperDailySource(context: Context): String? = prefs(context).getString("wallpaper_daily_source", null)
    fun saveWallpaperDailySource(context: Context, key: String) {
        prefs(context).edit { putString("wallpaper_daily_source", key) }
    }
    fun wallpaperDailyDay(context: Context): String? = prefs(context).getString("wallpaper_daily_day", null)
    fun saveWallpaperDailyDay(context: Context, day: String?) {
        prefs(context).edit { putString("wallpaper_daily_day", day) }
    }

    private const val HOME_APP_LIST = "home_app_list"
    private const val KEY_HIDDEN_PACKAGES = "hidden_packages"
    private const val KEY_APP_ORDER = "app_order"
}
