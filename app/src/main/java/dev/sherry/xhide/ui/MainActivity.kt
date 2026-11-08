package dev.sherry.xhide.ui

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sherry.xhide.BuildConfig
import dev.sherry.xhide.R
import dev.sherry.xhide.boot.SettingsEntryPoint
import dev.sherry.xhide.core.ActivationProbe
import dev.sherry.xhide.core.HostPackage
import dev.sherry.xhide.core.IconRestoreReceiver
import dev.sherry.xhide.core.LogExport
import dev.sherry.xhide.core.showToast
import kotlinx.coroutines.delay

/**
 * Runs in the module's own process. It reads neither MMKV nor the injected process's log directory:
 * both live under WeChat's UID. Activation is proven instead by a live broadcast round trip
 * (ActivationProbe), re-probed on every resume; log export is delegated to the injected process the
 * same way. Otherwise the screen stays a hero, one CTA, and three small cards.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            XhideTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MainScreen(
                        weChatInstalled = weChatInstalled(),
                        onOpenSettings = ::openSettingsInWeChat,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 打开即刷新：query 自己清掉上一轮结果并置 checking，UI 靠 snapshot state 重绘。
        ActivationProbe.request(this)
    }

    private fun weChatInstalled(): Boolean = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(HostPackage, 0)
    }.isSuccess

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
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    // White translucent buttons keep the 111 backdrop readable through them (用户 2026-11-08).
    val translucentWhite = if (isSystemInDarkTheme()) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.55f)
    val translucentButtonColors = ButtonDefaults.buttonColors(
        containerColor = translucentWhite,
        contentColor = MaterialTheme.colorScheme.primary,
    )
    var exportTick by remember { mutableStateOf(0) }
    var exportNonce by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(exportTick) {
        if (exportTick == 0) return@LaunchedEffect
        delay(3000)
        val nonce = exportNonce
        if (nonce != null && LogExport.isPending(nonce)) {
            showToast(context, context.getString(R.string.main_export_no_response))
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Image(
            painter = painterResource(R.drawable.app_bg),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = 0.3f,
            modifier = Modifier.matchParentSize(),
        )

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
                Box {
                    Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 26.dp)) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(R.mipmap.ic_launcher),
                                contentDescription = null,
                                modifier = Modifier.size(54.dp).clip(CircleShape),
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
                    ActivationChip(Modifier.align(Alignment.TopEnd).padding(14.dp))
                }
            }

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(18.dp),
                colors = translucentButtonColors,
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
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        stringResource(R.string.main_export_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            exportNonce = LogExport.request(context)
                            exportTick++
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = translucentButtonColors,
                    ) {
                        Text(stringResource(R.string.main_export_btn))
                    }
                }
            }

            SectionHead(stringResource(R.string.icon_section_title))
            SheetCard {
                IconHideRow()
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
}

/** Top-right of the hero: live activation state; tapping re-probes on demand as well. */
@Composable
private fun ActivationChip(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val pong = ActivationProbe.lastPong
    val checking = ActivationProbe.checking
    LaunchedEffect(checking) {
        if (checking) {
            delay(2000)
            ActivationProbe.markTimeout()
        }
    }
    val on = pong != null
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (on) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
        },
        modifier = modifier.clickable { ActivationProbe.request(context) },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(
                        if (on) MaterialTheme.colorScheme.primary
                        else if (checking) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error
                    ),
            )
            Text(
                stringResource(
                    if (on) R.string.activation_on
                    else if (checking) R.string.activation_checking
                    else R.string.activation_off
                ),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The launcher entry is an activity-alias, but OEM launcher shortcuts often cache the concrete
 * MainActivity component, so hiding flips BOTH: alias off removes the declared entry, MainActivity
 * off makes the stale shortcut disappear too. DONT_KILL_APP keeps this page alive through the tap;
 * recovery is the WeChat sheet's 重新显示 broadcast (IconRestoreReceiver re-enables both).
 */
@Composable
private fun IconHideRow() {
    val context = LocalContext.current
    val pm = context.packageManager
    val alias = ComponentName(context.packageName, IconRestoreReceiver.ALIAS)
    val main = ComponentName(context.packageName, IconRestoreReceiver.MAIN_ACTIVITY)
    var hidden by remember { mutableStateOf(pm.getComponentEnabledSetting(alias) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) }
    fun apply(next: Boolean) {
        val state = if (next) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        runCatching {
            pm.setComponentEnabledSetting(main, state, PackageManager.DONT_KILL_APP)
            pm.setComponentEnabledSetting(alias, state, PackageManager.DONT_KILL_APP)
        }.onFailure { android.util.Log.w("xhide/App", "icon toggle threw", it) }
        val aliasState = pm.getComponentEnabledSetting(alias)
        val mainState = pm.getComponentEnabledSetting(main)
        android.util.Log.i("xhide/App", "icon toggle next=$next readback alias=$aliasState main=$mainState")
        // The switch mirrors the readback, not the wish: a launcher that killed us mid-flip would
        // otherwise show 已隐藏 while the icon is still there.
        hidden = aliasState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { apply(!hidden) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.icon_hide_label), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.icon_hide_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = hidden, onCheckedChange = ::apply)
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