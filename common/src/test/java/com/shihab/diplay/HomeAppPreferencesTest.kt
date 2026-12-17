// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay

import android.app.Activity
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shihab.diplay.host.R
import com.shihab.diplay.ui.DiPlayDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN")
class HomeAppPreferencesTest {
    private fun app(name: String, system: Boolean = false) =
        CarAppCatalog.App(name, Intent(), name, isSystem = system)

    @Test fun bothPanelsRespectLegacyPreferencesAndStableOrder() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = ctx.getSharedPreferences("home_app_list", 0)
        prefs.edit().putString("hidden_packages", "b,missing").putString("app_order", "b,d").apply()
        val apps = listOf(app("a"), app("b"), app("c"), app("d"))
        val expected = listOf(apps[3], apps[0], apps[2])
        assertEquals(expected, DiPlayPreferences.shownApps(ctx, apps))
        assertEquals(expected, CarPlayAppPanels.shownApps(ctx, apps))
        DiPlayPreferences.saveHomeAppHidden(ctx, emptySet())
        DiPlayPreferences.saveHomeAppOrder(ctx, listOf("c", "a"))
        assertEquals("c,a", prefs.getString("app_order", null))
        assertEquals("", prefs.getString("hidden_packages", null))
    }

    @Test fun launchFlagsDoNotMutateCachedIntent() {
        val entry = app("a")
        entry.launchIntent().putExtra("temporary", true)
        assertEquals(0, entry.launch.flags)
        assertEquals(false, entry.launchIntent().hasExtra("temporary"))
    }

    @Test fun categoryTogglePublishesOneSnapshotAndReusesRows() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val changes = mutableListOf<Set<String>>()
        val dialog = DiPlayDialog.showManageApps(
            activity, listOf(app("a", true), app("b", true), app("c")),
            setOf("missing"), { changes.add(it) }, {},
        )
        try {
            val root = dialog.window!!.decorView
            val row = requireNotNull(findLabel(root, "a"))
            val category = requireNotNull(findLabel(root, activity.getString(R.string.dialog_category_system)))
            (category.parent as View).performClick()
            assertEquals(listOf(setOf("missing", "a", "b")), changes)
            assertSame(row, findLabel(root, "a"))
            (category.parent as View).performClick()
            assertEquals(listOf(setOf("missing", "a", "b"), setOf("missing")), changes)
        } finally {
            dialog.dismiss()
            activity.finish()
        }
    }

    private fun findLabel(view: View, text: String): TextView? {
        if (view is TextView && view.text.toString() == text) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findLabel(view.getChildAt(i), text)?.let { return it }
        }
        return null
    }
}
