package dev.sherry.xhide.ui

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sherry.xhide.R
import dev.sherry.xhide.boot.BootReport
import dev.sherry.xhide.core.Boot
import dev.sherry.xhide.core.Prefs

fun showDiagnostics(activity: Activity) {
    showComposeDialog(activity) { DiagnosticsBlock() }
}

/**
 * Boot state as data, not as an error dialog: on a WeChat update the honest symptom is "several
 * surfaces silently stopped", and the user needs to be able to tell a version mismatch apart from a
 * broken feature.
 */
@Composable
fun diagnosticsRows(): List<Pair<String, String>> {
    val context = LocalContext.current
    return buildList<Pair<String, String>> {
        add(stringResource(R.string.diag_framework) to BootReport.framework)
        add(stringResource(R.string.diag_process) to "${BootReport.processName} (${BootReport.processKind})")
        add(stringResource(R.string.diag_wechat) to BootReport.wechatVersion)
        add(stringResource(R.string.diag_native) to BootReport.nativeLibraries.ifEmpty { "-" })
        add(
            stringResource(R.string.diag_resources) to stringResource(
                if (BootReport.resourcesInjected) R.string.diag_injected else R.string.diag_not_injected
            )
        )
        add(
            stringResource(R.string.diag_dex) to stringResource(
                if (BootReport.dexBridgeMatches > 0) R.string.diag_dex_available else R.string.diag_dex_unavailable
            )
        )
        add(stringResource(R.string.diag_settings_entry) to BootReport.settingsEntryHooks.joinToString().ifEmpty { "-" })
        add(stringResource(R.string.diag_prefs) to prefsProbe(context))
        BootReport.failure?.let { add(stringResource(R.string.diag_startup_failure) to it) }
    }
}

@Composable
fun DiagnosticsBlock(sheetStyle: Boolean = false) {
    val rows = diagnosticsRows()
    val issues = Boot.diagnostics()
    val expected = Boot.expectedDiagnostics()

    val body: @Composable ColumnScope.() -> Unit = {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            rows.forEach { (label, value) ->
                Text(label, style = MaterialTheme.typography.labelMedium)
                Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
            }
            if (issues.isNotEmpty()) {
                Text(
                    stringResource(R.string.diag_unresolved),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
                issues.forEach { issue ->
                    Text(issue, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            if (expected.isNotEmpty()) {
                Text(
                    stringResource(R.string.diag_expected),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                expected.forEach { issue ->
                    Text(
                        issue,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    // Inside the V7 drawer the tab already says 诊断, so the block is embedded in a sheet card
    // rather than adding a second section heading. Standalone diagnostics keeps its old Section.
    if (sheetStyle) SheetCard(content = body)
    else Section(stringResource(R.string.diag_title), content = body)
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
