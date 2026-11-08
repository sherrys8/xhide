package dev.sherry.xhide.core

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import dev.sherry.xhide.BuildConfig
import java.io.File
import kotlin.io.path.pathString

/**
 * The module app cannot read WeChat's log directory, so export is delegated to the injected process
 * over a nonce-tagged broadcast; the result broadcast carries the destination path back for the
 * toast. API 29+ writes through MediaStore (no storage permission needed); API 28 falls back to a
 * direct copy, which only works if the host holds legacy storage permission.
 */
object LogExport {
    const val ACTION_REQUEST = "dev.sherry.xhide.EXPORT_LOGS"
    const val ACTION_RESULT = "dev.sherry.xhide.EXPORT_LOGS_RESULT"
    internal const val EXTRA_NONCE = "nonce"
    internal const val EXTRA_MESSAGE = "message"

    val defaultDir: File
        get() = File(Environment.getExternalStorageDirectory(), "Download/xhide")

    private var pendingNonce: String? = null

    fun request(context: Context): String {
        val nonce = java.util.UUID.randomUUID().toString()
        pendingNonce = nonce
        context.sendBroadcast(Intent(ACTION_REQUEST).setPackage(HostPackage).putExtra(EXTRA_NONCE, nonce))
        return nonce
    }

    fun isPending(nonce: String): Boolean = pendingNonce == nonce

    internal fun matches(nonce: String): Boolean {
        if (nonce != pendingNonce) return false
        pendingNonce = null
        return true
    }

    fun installResponder(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action != ACTION_REQUEST) return
                val nonce = intent.getStringExtra(EXTRA_NONCE) ?: return
                val message = runCatching { exportNow(c) }
                    .getOrElse { "导出失败：${it.message ?: it::class.java.simpleName}" }
                c.sendBroadcast(
                    Intent(ACTION_RESULT)
                        .setPackage(BuildConfig.APPLICATION_ID)
                        .putExtra(EXTRA_NONCE, nonce)
                        .putExtra(EXTRA_MESSAGE, message)
                )
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_REQUEST), ContextCompat.RECEIVER_EXPORTED)
    }

    /** Also called directly by the in-WeChat diagnostics sheet, which already lives in the host process. */
    internal fun exportNow(context: Context): String {
        // One file per day in the log dir; the user's call (2026-11-08) is to ship today's only.
        val name = "xhide-${java.time.LocalDate.now()}.log"
        val file = File(Paths.logs.pathString, name)
        if (!file.isFile) return "今天还没有日志文件（$name）"
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) copyViaMediaStore(context, file) else copyDirect(file)
        }.onFailure {
            Logger.w("LogExport", "export failed for ${file.name}", it)
            return "导出失败：写入 ${defaultDir.absolutePath}/ 被拒绝"
        }
        return "已导出 $name 到 ${defaultDir.absolutePath}/"
    }

    private fun copyDirect(file: File) {
        defaultDir.mkdirs()
        file.copyTo(File(defaultDir, file.name), overwrite = true)
    }

    private fun copyViaMediaStore(context: Context, file: File) {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        resolver.delete(collection, "${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(file.name))
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/xhide")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("MediaStore insert returned null")
        resolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { it.copyTo(out) }
        } ?: error("no output stream")
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    }
}

class LogExportResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != LogExport.ACTION_RESULT) return
        val nonce = intent.getStringExtra(LogExport.EXTRA_NONCE) ?: return
        if (!LogExport.matches(nonce)) return
        showToast(context, intent.getStringExtra(LogExport.EXTRA_MESSAGE) ?: "导出完成")
    }
}