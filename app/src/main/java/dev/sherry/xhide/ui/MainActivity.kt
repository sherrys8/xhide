package dev.sherry.xhide.ui

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sherry.xhide.BuildConfig
import dev.sherry.xhide.R
import dev.sherry.xhide.boot.SettingsEntryPoint
import dev.sherry.xhide.core.HostPackage

/**
 * Runs in the module's own process. It reads neither MMKV nor the injected process's log directory:
 * both live under WeChat's UID and are unreachable from here, so anything this screen could claim
 * about injection status would be a guess. V7 keeps this screen to a hero, one CTA, and two plain
 * information cards — no hidden list, no surfaces, no appearance switches.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            XhideTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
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
        "Android/data/$HostPackage/${BuildConfig.TAG}/logs"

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
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 20.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 26.dp)) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                    )
                }
                Spacer(Modifier.height(15.dp))
                Text(
                    "xhide",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    stringResource(R.string.main_hero_tagline),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Button(
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Text(stringResource(R.string.main_open_settings), fontWeight = FontWeight.Bold)
        }
        if (!weChatInstalled) {
            Text(
                stringResource(R.string.main_wechat_not_installed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp, start = 4.dp),
            )
        }

        Spacer(Modifier.height(18.dp))
        SectionHead(stringResource(R.string.main_how_to_title))
        SheetCard {
            InfoRow(
                title = "两种方式",
                body = stringResource(R.string.main_how_to_text),
            )
        }

        SectionHead(stringResource(R.string.main_log_section))
        SheetCard {
            InfoRow(
                title = stringResource(R.string.main_log_dir),
                body = "$logDirectory\n${stringResource(R.string.main_log_card_text)}",
            )
        }

        Spacer(Modifier.height(18.dp))
        Text(
            BuildConfig.VERSION_NAME,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
private fun SectionHead(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
}

@Composable
private fun InfoRow(title: String, body: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        Text(
            body,
            style = MaterialTheme.typography.bodySmall,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 5.dp),
        )
    }
}
