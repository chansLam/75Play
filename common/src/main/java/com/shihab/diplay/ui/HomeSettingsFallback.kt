package com.shihab.diplay.ui

import android.content.ComponentName
import com.shihab.diplay.OemSettingsIntents
import com.shihab.diplay.RootShell

/** The UI thread owns pending requests. Only the blocking OEM fallback runs on the worker. */
internal class HomeSettingsFallback(
    private val post: (() -> Unit) -> Unit,
    private val launch: (ComponentName) -> Boolean = { component ->
        RootShell.exec("su", "am start -n " + component.flattenToShortString(), 3_000L)
            ?.contains("Starting") == true
    },
) {
    private var worker: Thread? = null
    val pending: Boolean get() = worker != null

    fun start(onFailure: () -> Unit) {
        if (pending) return
        val task = Thread({
            val current = Thread.currentThread()
            val opened = OemSettingsIntents.candidates.any { component ->
                if (current.isInterrupted) return@Thread
                launch(component)
            }
            post {
                // A result can already be queued when the user changes tabs.
                if (worker === current) {
                    worker = null
                    if (!opened) onFailure()
                }
            }
        }, "home-settings-fallback")
        task.isDaemon = true
        worker = task
        task.start()
    }

    fun cancel() {
        worker?.interrupt()
        worker = null
    }
}
