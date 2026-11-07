package dev.sherry.xhide.core

import android.util.Log
import java.io.File
import java.io.FileWriter
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.div
import kotlin.io.path.pathString

object Logger {

    private const val QUEUE_CAPACITY = 4096
    private const val BATCH_SIZE = 64
    private const val MAX_AGE_DAYS = 3L

    private val fileNameDate = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val lineStamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    private val queue = LinkedBlockingQueue<Record>(QUEUE_CAPACITY)
    private val dropped = AtomicInteger()

    private var writer: FileWriter? = null
    private var writerDate: LocalDate? = null

    private class Record(
        val level: String,
        val tag: String?,
        val message: String,
        val throwable: Throwable?,
        val at: LocalDateTime,
    )

    init {
        Thread(::writeLoop, "xhide-log-writer").apply {
            isDaemon = true
            start()
        }
    }

    fun d(tag: String?, message: String) = log("D", tag, message, null)

    fun i(tag: String?, message: String) = log("I", tag, message, null)

    fun w(tag: String?, message: String) = log("W", tag, message, null)

    fun w(tag: String?, message: String, throwable: Throwable) = log("W", tag, message, throwable)

    fun e(tag: String?, message: String) = log("E", tag, message, null)

    fun e(tag: String?, message: String, throwable: Throwable) = log("E", tag, message, throwable)

    private fun log(level: String, tag: String?, message: String, throwable: Throwable?) {
        Log.println(logcatPriority(level), if (tag == null) LogTagPrefix else "$LogTagPrefix/$tag", message)
        throwable?.let { Log.println(logcatPriority(level), "$LogTagPrefix/$tag", Log.getStackTraceString(it)) }

        if (!queue.offer(Record(level, tag, message, throwable, LocalDateTime.now()))) {
            dropped.incrementAndGet()
        }
    }

    private fun logcatPriority(level: String): Int = when (level) {
        "V" -> Log.VERBOSE
        "D" -> Log.DEBUG
        "I" -> Log.INFO
        "W" -> Log.WARN
        else -> Log.ERROR
    }

    private fun writeLoop() {
        while (true) {
            val batch = ArrayList<Record>(BATCH_SIZE)
            batch += queue.take()
            queue.drainTo(batch, BATCH_SIZE - 1)
            writeBatch(batch)
        }
    }

    private fun writeBatch(batch: List<Record>) {
        for (record in batch) {
            val current = writerFor(record.at.toLocalDate()) ?: continue
            runCatching { current.append(format(record)) }
        }
        reportDropped()
        // Flush every batch: an info-only session must still be readable in the file while the
        // process is alive, not only after something went wrong.
        runCatching { writer?.flush() }
    }

    private fun format(record: Record): String = buildString {
        append(lineStamp.format(record.at))
        append(' ').append(record.level).append('/')
        append(record.tag ?: "-").append(": ").append(record.message).append('\n')
        record.throwable?.let { append(Log.getStackTraceString(it)).append('\n') }
    }

    private fun writerFor(date: LocalDate): FileWriter? {
        writer?.let { if (writerDate == date) return it }
        runCatching { writer?.close() }
        writer = null
        writerDate = null

        val logsDir = runCatching { Paths.logs }.getOrNull() ?: return null
        pruneOldLogs(logsDir)
        return runCatching {
            FileWriter((logsDir / "xhide-${fileNameDate.format(date)}.log").pathString, true).also {
                writer = it
                writerDate = date
            }
        }.getOrNull()
    }

    private fun pruneOldLogs(logsDir: java.nio.file.Path) {
        val threshold = LocalDate.now().minusDays(MAX_AGE_DAYS)
        runCatching {
            File(logsDir.pathString).listFiles()?.forEach { file ->
                val name = file.name.removeSuffix(".log")
                if (!name.startsWith("xhide-")) return@forEach
                val date = runCatching { LocalDate.parse(name.removePrefix("xhide-"), fileNameDate) }.getOrNull()
                if (date != null && date.isBefore(threshold)) {
                    file.delete()
                }
            }
        }
    }

    private fun reportDropped() {
        val count = dropped.getAndSet(0)
        if (count == 0) return
        writer?.append("log queue overflow, $count record(s) dropped\n")
    }
}
