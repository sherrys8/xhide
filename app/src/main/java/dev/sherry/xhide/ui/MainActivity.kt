package dev.sherry.xhide.ui

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sherry.xhide.BuildConfig
import dev.sherry.xhide.R
import dev.sherry.xhide.boot.SettingsEntryPoint
import dev.sherry.xhide.core.HostPackage

/**
 * Runs in the module's own process. It reads neither MMKV nor the injected process's log directory:
 * both live under WeChat's UID and are unreachable from here, so anything this screen could claim
 * about injection status would be a guess.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            XhideTheme {
                Surface(modifier = Modifier.fillMaxWidth()) {
                    MainScreen(
                        weChatInstalled = weChatInstalled(),
                        logDirectory = logDirectory(),
                        onOpenSettings = ::openSettingsInWeChat,
                    )
                }
            }
        }
    }

    private fun weChatInstalled(): Boolean = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(HostPackage, 0)
    }.isSuccess

    private fun logDirectory(): String =
        "Android/data/$HostPackage/${BuildConfig.TAG}/logs（在内部存储里）"

    private fun openSettingsInWeChat() {
        val intent = Intent()
            .setComponent(ComponentName(HostPackage, "com.tencent.mm.ui.LauncherUI"))
            .putExtra(SettingsEntryPoint.EXTRA_OPEN_SETTINGS, true)
        runCatching { startActivity(intent) }
    }
}

@Composable
private fun MainScreen(
    weChatInstalled: Boolean,
    logDirectory: String,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
        Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodySmall)

        if (!weChatInstalled) {
            Text(stringResource(R.string.main_wechat_not_installed), color = MaterialTheme.colorScheme.error)
        }

        Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.main_open_settings))
        }
        Text(stringResource(R.string.main_open_settings_hint), style = MaterialTheme.typography.bodySmall)

        Text(stringResource(R.string.main_log_dir), style = MaterialTheme.typography.titleMedium)
        Text(logDirectory, style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.main_log_note), style = MaterialTheme.typography.bodySmall)
    }
}
