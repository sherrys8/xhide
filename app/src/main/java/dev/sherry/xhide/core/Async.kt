package dev.sherry.xhide.core

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

private val ioExecutor = Executors.newCachedThreadPool { runnable ->
    Thread(runnable, "xhide-io").apply { isDaemon = true }
}

private val mainHandler = Handler(Looper.getMainLooper())

fun background(block: () -> Unit) {
    ioExecutor.execute {
        try {
            block()
        } catch (error: Throwable) {
            Logger.e("Async", "background work failed", error)
        }
    }
}

fun mainPost(block: () -> Unit) {
    mainHandler.post(block)
}
