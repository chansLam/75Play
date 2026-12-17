package com.shihab.diplay

import android.content.Context
import androidx.multidex.MultiDexApplication
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DiPlayApplication : MultiDexApplication() {

    // Before MultiDex is ready, use only platform classes and private, fixed boot markers.
    override fun attachBaseContext(base: Context) {
        bootLog("attach-start", base)
        try {
            super.attachBaseContext(base)
            bootLog("attach-after-super-ok")
            // Privileged installs wipe JNI on boot. Put the libraries back before any class
            // loads them, or wired CarPlay fails after the USB dialog stops appearing.
            com.shihab.diplay.host.PrivilegedNativeLibraries.ensure(this)
        } catch (t: Throwable) {
            bootLog("attach-EXCEPTION " + t.javaClass.name, base)
            throw t
        }
    }

    override fun onCreate() {
        super.onCreate()
        // CrashRecordInstaller already owns recording. Keep only the wheel recovery hook here.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                com.shihab.diplay.host.SwcCarPlayKeys.forceOff(this)
            } catch (_: Throwable) {
                // A failed reset must not prevent the original crash from reaching Android.
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
        com.shihab.diplay.host.SwcCarPlayKeys.forceOff(this)
        bootLog("oncreate-done")
    }

    private fun bootLog(msg: String, context: Context = this) {
        try {
            val line = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date()) + " " + msg + "\n"
            appendBounded(File(context.filesDir, "diplay-boot.log"), line, 64 * 1024)
        } catch (_: Throwable) {
            // Boot diagnostics must never interrupt startup.
        }
    }

    companion object {
        private fun appendBounded(file: File, text: String, limit: Int) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            val length = minOf(bytes.size, limit)
            java.io.FileOutputStream(file, file.length() + length <= limit).use {
                it.write(bytes, 0, length)
            }
        }
    }
}
