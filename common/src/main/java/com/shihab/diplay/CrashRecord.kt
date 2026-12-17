package com.shihab.diplay

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

/** Redact before writing the last crash and again when reading older installations' reports. */
internal object CrashRecord {
    private const val FILE = "logs/last-crash.txt"
    private const val MAX_CAUSES = 4
    private const val MAX_FRAMES = 12
    private const val MAX_OWN_FRAMES = 6
    private const val MAX_MESSAGE = 120
    private var installed = false

    @Synchronized fun install(context: Context) {
        if (installed) return
        installed = true
        val file = File(context.applicationContext.filesDir, FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Recording must never replace the crash itself.
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(format(thread.name, error, System.currentTimeMillis()))
            }
            previous?.uncaughtException(thread, error)
        }
    }

    internal fun format(threadName: String, error: Throwable, atMillis: Long): String = buildString {
        appendLine("crash atEpochMs=$atMillis thread=${DiagnosticRedactor.redact(threadName)?.take(40) ?: "[omitted]"}")
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = error
        while (current != null && seen.size < MAX_CAUSES && seen.add(current)) {
            val message = current.message?.let(DiagnosticRedactor::redact)?.take(MAX_MESSAGE)
            appendLine((if (seen.size == 1) "" else "caused by ") + current.javaClass.name + (message?.let { ": $it" } ?: ""))
            fun appendFrame(frame: StackTraceElement) {
                DiagnosticRedactor.redact("  at $frame")?.let { appendLine(it) }
            }
            val frames = current.stackTrace
            frames.take(MAX_FRAMES).forEach(::appendFrame)
            // A crash inside a framework call fills the first frames with Android's own; the DiYou card's
            // startActivity crash (#463) lost the DiPlay code that called it. Keep the first few of ours.
            val rest = frames.asSequence().drop(MAX_FRAMES)
            val own = rest.filter(::ownFrame).take(MAX_OWN_FRAMES).toList()
            if (own.isNotEmpty()) {
                appendLine("  ... DiPlay frames further down:")
                own.forEach(::appendFrame)
            }
            val omitted = frames.size - MAX_FRAMES - own.size
            if (omitted > 0) appendLine("  ... ${omitted} more")
            current = current.cause
        }
    }

    private fun ownFrame(frame: StackTraceElement): Boolean =
        frame.className.startsWith("com.shilapi.") || frame.className.startsWith("com.shihab.")

    fun report(context: Context): String {
        val file = File(context.filesDir, FILE)
        if (!file.isFile) return "No crash recorded by this version."
        return runCatching { file.readLines().mapNotNull(DiagnosticRedactor::redact).joinToString("\n") }
            .getOrElse { "Crash record unreadable: ${it.javaClass.simpleName}" }
    }
}

/** Installs [CrashRecord] when the process starts, before any activity, receiver or service runs. */
class CrashRecordInstaller : ContentProvider() {
    override fun onCreate(): Boolean {
        context?.let(CrashRecord::install)
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
