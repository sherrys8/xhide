package dev.sherry.xhide.ui

import android.app.Activity
import android.content.Context
import dev.sherry.xhide.boot.BootReport
import dev.sherry.xhide.core.Features
import dev.sherry.xhide.core.Prefs

fun showDiagnostics(activity: Activity) {
    showComposeDialog(activity) {
        DiagnosticsScreen(rows = diagnosticRows(activity), issues = Features.diagnostics())
    }
}

private fun diagnosticRows(context: Context): List<Pair<String, String>> = buildList {
    add("进程" to "${BootReport.processName} (${BootReport.processKind})")
    add("微信" to BootReport.wechatVersion)
    add("模块路径" to BootReport.modulePath)
    add("原生库" to BootReport.nativeLibraries)
    add("模块资源" to if (BootReport.resourcesInjected) "已注入" else "未注入")
    add("Dex 索引" to if (BootReport.dexBridgeMatches >= 0) "可用（LauncherUI ${BootReport.dexBridgeMatches} 项）" else "不可用")
    add("设置入口" to BootReport.settingsEntryHooks.joinToString(", ").ifEmpty { "无" })
    add("偏好存储" to prefsProbe(context))
    BootReport.failure?.let { add("启动异常" to it) }
}

/**
 * The store is opened in WeChat's own filesDir, so a write/read round trip here is what proves both
 * the storage path and the multi-process mode are usable.
 */
private fun prefsProbe(context: Context): String {
    val marker = "diag.last_seen"
    val stamp = System.currentTimeMillis()
    return runCatching {
        Prefs.putLong(marker, stamp)
        val readBack = Prefs.getLong(marker, 0L)
        if (readBack == stamp) "可读写（${context.dataDir}/files/mmkv）" else "写入后读回不一致"
    }.getOrElse { "不可用：${it::class.java.simpleName}" }
}
