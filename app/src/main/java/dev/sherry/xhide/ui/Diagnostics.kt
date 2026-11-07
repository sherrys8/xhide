package dev.sherry.xhide.ui

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sherry.xhide.R
import dev.sherry.xhide.boot.BootReport
import dev.sherry.xhide.core.Features
import dev.sherry.xhide.core.Prefs

fun showDiagnostics(activity: Activity) {
    showComposeDialog(activity) { DiagnosticsContent(activity) }
}

@Composable
private fun DiagnosticsContent(context: Context) {
    // The dialog window is transparent so the host theme cannot leak through, which means the
    // content has to bring its own surface or the text lands directly on WeChat's list.
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
    ) {
        val rows = buildList<Pair<String, String>> {
            add(stringResource(R.string.diag_framework) to BootReport.framework)
            add(stringResource(R.string.diag_process) to "${BootReport.processName} (${BootReport.processKind})")
            add(stringResource(R.string.diag_wechat) to BootReport.wechatVersion)
            add(stringResource(R.string.diag_module_path) to BootReport.modulePath)
            add(stringResource(R.string.diag_native) to BootReport.nativeLibraries.ifEmpty { "-" })
            add(
                stringResource(R.string.diag_resources) to
                    stringResource(if (BootReport.resourcesInjected) R.string.diag_injected else R.string.diag_not_injected)
            )
            add(
                stringResource(R.string.diag_dex) to if (BootReport.dexBridgeMatches >= 0) {
                    stringResource(R.string.diag_dex_available, BootReport.dexBridgeMatches)
                } else {
                    stringResource(R.string.diag_dex_unavailable)
                }
            )
            add(stringResource(R.string.diag_settings_entry) to BootReport.settingsEntryHooks.joinToString().ifEmpty { "-" })
            add(stringResource(R.string.diag_prefs) to prefsProbe(context))
            BootReport.failure?.let { add(stringResource(R.string.diag_startup_failure) to it) }
        }
        val issues = Features.diagnostics()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        ) {
            Text(stringResource(R.string.diag_title), style = MaterialTheme.typography.titleLarge)
            rows.forEach { (label, value) ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(label, style = MaterialTheme.typography.labelMedium)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (issues.isNotEmpty()) {
                Text(
                    stringResource(R.string.diag_unresolved),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
                issues.forEach { issue ->
                    Text(issue, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/**
 * The store lives in WeChat's own filesDir, so a write/read round trip here is what proves both the
 * path and multi-process mode are usable from the injected process.
 */
private fun prefsProbe(context: Context): String {
    val key = "diag.last_seen"
    val stamp = System.currentTimeMillis()
    return runCatching {
        Prefs.putLong(key, stamp)
        val readBack = Prefs.getLong(key, 0L)
        if (readBack == stamp) "可读写（${context.dataDir}/files/mmkv）" else "写入后读回不一致"
    }.getOrElse { "不可用：${it::class.java.simpleName}" }
}
