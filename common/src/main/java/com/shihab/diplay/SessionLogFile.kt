package com.shihab.diplay

import com.shihab.diplay.compat.realSdkInt
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Process-wide live session log so exporters can flush before reading `files/logs`. */
internal object ActiveSessionLog {
    @Volatile
    var current: SessionLogFile? = null

    fun flush() { current?.flush() }
}

/** Bounded, private diagnostics. Each write is redacted before touching storage. */
internal class SessionLogFile(val file: File, private val archiveBase: String = "previous") : Closeable {
    private val closed = CountDownLatch(1)
    private val dropped = AtomicInteger()
    // Reserve admission for flush/reset/close even during a burst of debug output.
    private val pendingLines = AtomicInteger()
    @Volatile
    private var accept = true
    // Writer-thread state. Keeping one buffered stream open replaces the old open/append/close per
    // line (a FUSE/flash open+close for every diagnostic line on KitKat). Buffered bytes are flushed
    // whenever the queue drains, on flush(), before rotation and on close.
    private var out: BufferedWriter? = null
    private var outBytes = 0L
    // Per-instance archive names so multiple logs (diplay.log, connect.log) never collide on the
    // same "previous.log" when they live in the same directory.
    private val archiveNames: List<String> =
        if (realSdkInt() < 21) listOf("$archiveBase.log", "$archiveBase-2.log")
        else listOf("$archiveBase.log") + (2..7).map { "$archiveBase-$it.log" }

    fun reset(header: String) {
        val safeHeader = DiagnosticRedactor.redact(header) ?: "[session header omitted]"
        runOnWriter {
            closeOut()
            file.parentFile?.mkdirs()
            rotate()
            file.writeText("")
            write(safeHeader + "\n")
        }
    }

    fun append(line: String) {
        if (!accept) return
        val safe = DiagnosticRedactor.redact(line) ?: return
        enqueueLine(safe)
    }

    @Synchronized
    private fun enqueueLine(safe: String) {
        if (!accept) return
        if (pendingLines.get() >= MAX_PENDING_LINES) {
            dropped.incrementAndGet()
            return
        }
        pendingLines.incrementAndGet()
        runOnWriter {
            pendingLines.decrementAndGet()
            val skipped = dropped.getAndSet(0)
            if (skipped > 0) write("[log] skipped $skipped lines during backlog\n")
            if (currentLength() > MAX_BYTES) {
                closeOut()
                rotate()
                file.writeText("")
            }
            write(safe + "\n")
        }
    }

    /** Writer thread only. */
    private fun write(text: String) {
        // An exporter/cleaner may delete the log while it is open; reopen instead of writing
        // into an unlinked inode.
        if (out != null && !file.exists()) closeOut()
        val stream = out ?: run {
            file.parentFile?.mkdirs()
            outBytes = if (file.exists()) file.length() else 0L
            BufferedWriter(OutputStreamWriter(FileOutputStream(file, true), Charsets.UTF_8), BUFFER_CHARS)
                .also { out = it }
        }
        stream.write(text)
        outBytes += text.toByteArray(Charsets.UTF_8).size
        // Burst writes stay buffered; once nothing else is queued the line reaches the file.
        if (pendingLines.get() == 0) stream.flush()
    }

    /** Writer thread only. */
    private fun currentLength(): Long = if (out != null) outBytes else file.length()

    /** Writer thread only. */
    private fun closeOut() {
        val stream = out ?: return
        out = null
        runCatching { stream.flush() }
        runCatching { stream.close() }
    }

    /** Blocks until previously queued writes finish (tests / export). */
    fun flush(timeoutMs: Long = 5_000L): Boolean {
        val done = CountDownLatch(1)
        writer.execute {
            try {
                out?.flush()
            } catch (_: java.io.IOException) {
                closeOut()
            } finally {
                done.countDown()
            }
        }
        return done.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun runOnWriter(block: () -> Unit) {
        if (!accept) return
        writer.execute {
            runCatching(block).onFailure { closeOut() }
        }
    }

    private fun rotate() {
        if (!file.exists() || file.length() == 0L) return
        for (index in archiveNames.lastIndex downTo 1) {
            val source = File(file.parentFile, archiveNames[index - 1])
            val destination = File(file.parentFile, archiveNames[index])
            if (source.exists()) source.copyTo(destination, overwrite = true)
        }
        file.copyTo(File(file.parentFile, archiveNames.first()), overwrite = true)
    }

    override fun close() {
        synchronized(this) {
            if (accept) {
                accept = false
                writer.execute {
                    closeOut()
                    closed.countDown()
                }
            }
        }
        // Never block Activity/Service destruction on flash I/O.
        if (!onMainThread()) runCatching { closed.await(OFF_MAIN_CLOSE_WAIT_MS, TimeUnit.MILLISECONDS) }
    }

    private fun onMainThread(): Boolean = runCatching {
        android.os.Looper.getMainLooper()?.thread === Thread.currentThread()
    }.getOrDefault(false)

    companion object {
        // Serialize old-session close and new-session rotation even on rapid Activity recreation.
        private val writer = ThreadPoolExecutor(
            1, 1, 15L, TimeUnit.SECONDS, LinkedBlockingQueue<Runnable>(),
            ThreadFactory { task -> Thread(task, "diplay-session-log").apply { isDaemon = true } },
        ).apply { allowCoreThreadTimeOut(true) }

        const val MAX_BYTES = 512 * 1024L
        private const val BUFFER_CHARS = 8 * 1024
        private const val MAX_PENDING_LINES = 2048
        private const val OFF_MAIN_CLOSE_WAIT_MS = 5_000L
        // KitKat flash + 2 GB RAM: fewer rotated copies (each rotate copies whole files).
        private val ARCHIVE_NAMES: List<String> =
            if (realSdkInt() < 21) {
                listOf("previous.log", "previous-2.log")
            } else {
                listOf("previous.log") + (2..7).map { "previous-$it.log" }
            }
        private val CONNECT_ARCHIVE_NAMES: List<String> =
            if (realSdkInt() < 21) {
                listOf("connect-prev.log", "connect-prev-2.log")
            } else {
                listOf("connect-prev.log") + (2..7).map { "connect-prev-$it.log" }
            }
        val REPORT_NAMES = ARCHIVE_NAMES.reversed() + "diplay.log" + CONNECT_ARCHIVE_NAMES.reversed() + "connect.log"
    }
}
