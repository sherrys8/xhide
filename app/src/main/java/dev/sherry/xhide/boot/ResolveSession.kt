package dev.sherry.xhide.boot

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.os.Bundle
import android.os.Process
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.WordBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tencent.mm.ui.LauncherUI
import dev.sherry.xhide.R
import dev.sherry.xhide.core.DexOwner
import dev.sherry.xhide.core.DexResolve
import dev.sherry.xhide.core.DexStatus
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.LogExport
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.background
import dev.sherry.xhide.core.getTopMostActivity
import dev.sherry.xhide.core.mainPost
import dev.sherry.xhide.core.showToast
import dev.sherry.xhide.ui.showComposeDialog

/**
 * The from-scratch resolution launch: hooks stay unininstalled, the first resumed LauncherUI gets a
 * prompt (开始解析 / 稍后), and choosing 开始解析 runs the background scan behind a compact progress
 * dialog. The stamp is committed only when resolution finishes, so 稍后 keeps asking next launch.
 */
object ResolveSession {

    private const val TAG = "ResolveSession"

    private class Row(val owner: String, val key: String) {
        var status by mutableStateOf(DexStatus.PENDING)
        var message by mutableStateOf<String?>(null)
    }

    internal val rows = mutableStateListOf<Row>()

    /** null = no dialog pending; prompt → play → done. */
    internal var phase by mutableStateOf<String?>(null)

    private var started = false
    private var owners: List<DexOwner> = emptyList()
    private var dialog: Dialog? = null

    fun prompt(owners: List<DexOwner>) {
        if (started) return
        started = true
        this.owners = owners
        owners.filter { it.appliesToCurrentProcess() }.forEach { owner ->
            owner.dexDelegates.forEach { rows += Row(owner.ownerName, it.key) }
        }
        phase = "prompt"
        // Same rule as the settings entry: no dialog against a half-created LauncherUI token.
        HostInfo.application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity is LauncherUI) {
                    HostInfo.application.unregisterActivityLifecycleCallbacks(this)
                    show(activity)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    internal fun startResolution() {
        // Old descriptors are keyed without the stamp; they must be gone before a fresh scan,
        // or resolve() would just restore them and call it a day.
        DexResolve.clearCache()
        rows.forEach { it.status = DexStatus.PENDING; it.message = null }
        phase = "play"
        background {
            DexResolve.resolve(owners) { delegate ->
                mainPost {
                    val row = rows.firstOrNull { it.owner == delegate.owner.ownerName && it.key == delegate.key }
                    if (row != null) {
                        row.status = delegate.diagnostic.status
                        row.message = delegate.diagnostic.message
                    }
                }
            }
            mainPost {
                // Only a finished scan earns the stamp: a 稍后 or a mid-scan kill asks again next launch.
                DexResolve.commitStamp()
                phase = "done"
                Logger.i(
                    TAG,
                    "fresh resolution finished: ${rows.count { it.status == DexStatus.SUCCESS }} ok, " +
                        "${rows.count { it.status == DexStatus.UNEXPECTED_FAILURE }} failed"
                )
                showOverTop()
            }
        }
    }

    internal fun dismiss() {
        runCatching { dialog?.dismiss() }
    }

    private fun showOverTop() {
        if (dialog?.isShowing == true) return
        getTopMostActivity()?.let { show(it) }
    }

    private fun show(activity: Activity) {
        runCatching { dialog?.dismiss() }
        dialog = showComposeDialog(activity) { ResolveDialogContent() }
    }
}

@Composable
private fun ResolveDialogContent() {
    val context = LocalContext.current
    val rows = ResolveSession.rows
    val failed = rows.filter { it.status == DexStatus.UNEXPECTED_FAILURE }

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            stringResource(R.string.resolve_title),
            fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold,
        )
        when (ResolveSession.phase) {
            "play" -> {
                val done = rows.count { it.status != DexStatus.PENDING }
                LinearProgressIndicator(
                    progress = if (rows.isEmpty()) 0f else done.toFloat() / rows.size,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.resolve_progress),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(R.string.resolve_progress_format, done, rows.size),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            "done" -> {
                Text(
                    stringResource(if (failed.isEmpty()) R.string.resolve_done else R.string.resolve_failed),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                failed.forEach { row ->
                    Text(
                        stringResource(R.string.resolve_bad_format, row.owner, row.key, row.message.orEmpty()),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        wordBreak = WordBreak.BreakAll,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (failed.isNotEmpty()) {
                    Button(
                        onClick = {
                            background {
                                val message = LogExport.exportNow(context)
                                mainPost { showToast(context, message) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.main_export_btn))
                    }
                }
                Text(
                    stringResource(R.string.resolve_done_sub),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { ResolveSession.dismiss() }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.resolve_later))
                    }
                    Button(
                        onClick = { Process.killProcess(Process.myPid()) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.resolve_restart))
                    }
                }
            }
            else -> {
                Text(
                    stringResource(R.string.resolve_prompt_body),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { ResolveSession.dismiss() }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.resolve_later))
                    }
                    Button(onClick = { ResolveSession.startResolution() }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.resolve_start))
                    }
                }
            }
        }
    }
}