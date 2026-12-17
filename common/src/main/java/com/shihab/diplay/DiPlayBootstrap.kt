package com.shihab.diplay

import android.content.Context
import com.shihab.diplay.airplay.AirPlayIdentity
import com.shihab.diplay.host.RootController
import com.shihab.diplay.mfi.LocalMfiAuthenticationClient
import com.shihab.diplay.orchestration.MfiTarget
import com.shihab.diplay.util.AppLog
import java.io.File
import java.security.MessageDigest

/** Installs the private beta's experimental identity. It has no remote fallback. */
internal object DiPlayBootstrap {
    @Volatile private var ready = false
    @Volatile private var privilegedSyncStarted = false

    @Synchronized fun ensure(context: Context, mfiTarget: MfiTarget) {
        syncPrivilegedCopy(context.applicationContext)
        if (mfiTarget != MfiTarget.LOCAL) return
        if (ready) return
        val privateRoot = context.filesDir
        val target = File(privateRoot, LocalMfiAuthenticationClient.DIRECTORY)
        // Fast path: a previously validated install whose stamp still matches. Skip ECDSA
        // round-trip and BC provider warm-up on every cold start — that cost dominates on
        // Freescale / KitKat head units. Missing stamp, APK update, or file change falls through.
        if (target.isDirectory && AUTH_FILES.all { File(target, it).isFile } &&
            stampMatches(target, context)
        ) {
            ready = true
            return
        }
        if (target.isDirectory && AUTH_FILES.all { File(target, it).isFile } &&
            runCatching { LocalMfiAuthenticationClient.load(target) }.isSuccess
        ) {
            writeStamp(target, context)
            ready = true
            return
        }
        val staging = File(privateRoot, "offline-mfi-staging")
        staging.deleteRecursively()
        check(staging.mkdirs()) { "Could not prepare local authentication" }
        staging.setReadable(false, false); staging.setReadable(true, true)
        staging.setExecutable(false, false); staging.setExecutable(true, true)
        try {
            for (name in AUTH_FILES) {
                val file = File(staging, name)
                context.assets.open("offline-mfi/$name").use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
                file.setReadable(false, false); file.setReadable(true, true)
                file.setWritable(false, false); file.setWritable(true, true)
            }

            // Validate the APK-bundled identity before it can replace a previous installation.
            LocalMfiAuthenticationClient.load(staging)
            val currentValid = runCatching { LocalMfiAuthenticationClient.load(target) }.isSuccess
            if (!currentValid || !sameAuthenticationFiles(target, staging)) {
                val previous = File(privateRoot, "offline-mfi-previous")
                previous.deleteRecursively()
                if (target.exists()) {
                    check(target.renameTo(previous)) { "Could not rotate previous local authentication" }
                }
                try {
                    check(staging.renameTo(target)) { "Could not install local authentication" }
                    previous.deleteRecursively()
                } catch (error: Throwable) {
                    if (!target.exists() && previous.exists()) previous.renameTo(target)
                    throw error
                }
            }
        } finally {
            staging.deleteRecursively()
        }
        LocalMfiAuthenticationClient.load(target)
        writeStamp(target, context)
        AirPlayPersistence.saveDebugLogsEnabled(context, false)
        ready = true
    }

    /**
     * Copies the running /data/app APK over the existing privileged copy. Runs once per process
     * on the first bootstrap call, off the caller's thread, and never reboots.
     */
    private fun syncPrivilegedCopy(context: Context) {
        if (privilegedSyncStarted) return
        privilegedSyncStarted = true
        Thread {
            val root = RootController(context)
            AppLog.i(
                "DiPlayPrivSync",
                "source=${context.applicationInfo.sourceDir} privileged=${root.isPrivilegedInstall()} " +
                    "privCopy=${root.hasPrivilegedCopy()}",
            )
            val result = runCatching { root.syncPrivilegedCopyIfNeeded() }
            val sync = result.getOrNull()
            when {
                result.isFailure -> AppLog.w(
                    "DiPlayPrivSync",
                    "privileged copy sync failed: ${result.exceptionOrNull()?.javaClass?.simpleName}",
                )
                sync?.error != null -> AppLog.w("DiPlayPrivSync", "privileged copy sync: ${sync.error}")
                sync?.copied == true -> AppLog.i(
                    "DiPlayPrivSync",
                    "copied current APK to /system/priv-app; restart the head unit to apply",
                )
            }
        }.apply { isDaemon = true }.start()
    }

    private fun sameAuthenticationFiles(first: File, second: File): Boolean =
        AUTH_FILES.all { name ->
            val left = File(first, name)
            val right = File(second, name)
            left.isFile && right.isFile &&
                MessageDigest.isEqual(sha256(left), sha256(right))
        }

    private fun sha256(file: File): ByteArray =
        file.inputStream().use { stream ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest()
        }

    /** Length + mtime of each auth file plus APK versionCode. Cheap to read; invalidates on update. */
    private fun stampPayload(target: File, context: Context): String {
        val versionCode = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionCode
        }.getOrDefault(0)
        val files = AUTH_FILES.joinToString("|") { name ->
            val file = File(target, name)
            "$name:${file.length()}:${file.lastModified()}"
        }
        return "v1;$versionCode;$files"
    }

    private fun stampFile(target: File): File = File(target, STAMP_NAME)

    private fun stampMatches(target: File, context: Context): Boolean {
        val stamp = stampFile(target)
        if (!stamp.isFile) return false
        return runCatching { stamp.readText() == stampPayload(target, context) }.getOrDefault(false)
    }

    private fun writeStamp(target: File, context: Context) {
        val stamp = stampFile(target)
        runCatching {
            stamp.writeText(stampPayload(target, context))
            stamp.setReadable(false, false); stamp.setReadable(true, true)
            stamp.setWritable(false, false); stamp.setWritable(true, true)
        }
    }

    fun deviceId(identity: AirPlayIdentity): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(identity.publicKey).take(6).toByteArray()
        bytes[0] = ((bytes[0].toInt() and 0xfc) or 0x02).toByte()
        return bytes.joinToString(":") { "%02X".format(it.toInt() and 0xff) }
    }

    private val AUTH_FILES = listOf("identity.pk8", "certificate.p7b")
    private const val STAMP_NAME = ".validated"
}
