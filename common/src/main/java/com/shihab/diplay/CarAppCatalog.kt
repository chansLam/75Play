// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay

import android.content.Context
import com.shihab.diplay.host.R
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.LruCache

/**
 * Launchable head-unit apps shared by the home grid and CarPlay app panel.
 *
 * Tuned for KitKat / 2 GB head units (e.g. Freescale i.MX6Q): enumeration keeps labels and
 * intents only; icons are loaded lazily and downsampled into a small LRU cache.
 */
object CarAppCatalog {

    private const val CACHE_TTL_MS = 120_000L
    private const val ICON_CACHE_ENTRIES = 28

    data class App(
        val label: String,
        val launch: Intent,
        val packageName: String,
        /** Fully-qualified activity name when known; used for ResolveInfo-quality icons. */
        val activityName: String? = null,
        val isSystem: Boolean = false,
    ) {
        fun launchIntent(): Intent = Intent(launch)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    private data class Snapshot(
        val apps: List<App>,
        val loadedAt: Long,
    )

    @Volatile private var cache: Snapshot? = null
    private var generation = 0L
    private val iconCache = LruCache<String, Drawable.ConstantState>(ICON_CACHE_ENTRIES)

    fun peek(): List<App>? = cache?.apps

    fun isStale(): Boolean {
        val current = cache ?: return true
        return SystemClock.elapsedRealtime() - current.loadedAt >= CACHE_TTL_MS
    }

    @Synchronized fun invalidate() {
        generation++
        cache = null
        iconCache.evictAll()
    }

    fun enumerate(context: Context, forceRefresh: Boolean = false): List<App> {
        val request = synchronized(this) {
            if (!forceRefresh && !isStale()) return cache!!.apps
            ++generation
        }
        val list = enumerateFresh(context.applicationContext)
        // A package change or a newer query may have invalidated this scan while PackageManager ran.
        synchronized(this) {
            if (request == generation) cache = Snapshot(list, SystemClock.elapsedRealtime())
            return cache?.apps ?: list
        }
    }

    /** Downsampled icon for [app]; safe to call from the UI thread (cache hit) or a worker. */
    fun icon(context: Context, app: App, sizePx: Int): Drawable? {
        val key = "${app.packageName}/${app.activityName.orEmpty()}@$sizePx"
        iconCache.get(key)?.let { return it.newDrawable(context.resources).mutate() }
        val scaled = loadScaledIcon(context.applicationContext, app, sizePx.coerceAtLeast(24)) ?: return null
        scaled.constantState?.let { iconCache.put(key, it) }
        return scaled
    }

    private fun enumerateFresh(context: Context): List<App> {
        val pm = context.packageManager
        val byPackage = LinkedHashMap<String, App>()

        fun add(packageName: String, label: String, launch: Intent, activityName: String?, system: Boolean) {
            // Do NOT exclude DiPlay itself: the home software list intentionally shows the
            // current app so it can also be uninstalled from the head unit.
            if (byPackage.containsKey(packageName)) return
            byPackage[packageName] = App(
                label = label,
                launch = launch,
                packageName = packageName,
                activityName = activityName,
                isSystem = system,
            )
        }

        fun addResolve(info: ResolveInfo) {
            val activity = info.activityInfo ?: return
            val packageName = activity.packageName ?: return
            if (activity.name == CarAppLauncherActivity::class.java.name) return
            val launch = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(packageName, activity.name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val label = try {
                info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            } ?: packageName
            val flags = activity.applicationInfo?.flags ?: 0
            val system = (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            add(packageName, label, launch, activity.name, system)
        }

        // KitKat has no package-visibility filter: LAUNCHER is enough and avoids a
        // full getInstalledApplications() scan that loads ApplicationInfo for every package.
        queryActivities(pm, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
            .forEach(::addResolve)

        // 安卓设置：系统设置入口已从 DiPlay 设置面板移除，改为应用列表里的启动图标。
        // 车机 ROM 常删去 Settings 的 LAUNCHER 入口，这里显式补一个虚拟启动项。
        byPackage.putIfAbsent(
            "com.android.settings",
            App(
                label = context.getString(R.string.catalog_android_settings),
                launch = Intent(android.provider.Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                packageName = "com.android.settings",
                activityName = null,
                isSystem = true,
            ),
        )

        return byPackage.values.sortedBy { it.label.lowercase() }
    }

    private fun loadScaledIcon(context: Context, app: App, sizePx: Int): Drawable? {
        val pm = context.packageManager
        val raw = try {
            val component = app.launch.component
            if (component != null) pm.getActivityIcon(component) else pm.getApplicationIcon(app.packageName)
        } catch (_: Exception) {
            try {
                pm.getApplicationIcon(app.packageName)
            } catch (_: Exception) {
                null
            }
        } ?: return null

        val bitmap = drawableToBitmap(raw, sizePx) ?: return raw
        return BitmapDrawable(context.resources, bitmap)
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap? {
        return try {
            if (drawable is BitmapDrawable) {
                val src = drawable.bitmap ?: return null
                if (src.width == sizePx && src.height == sizePx) src
                else Bitmap.createScaledBitmap(src, sizePx, sizePx, true)
            } else {
                val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, sizePx, sizePx)
                drawable.draw(canvas)
                bmp
            }
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun queryActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> = try {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, 0)
    } catch (_: Exception) {
        emptyList()
    }
}
