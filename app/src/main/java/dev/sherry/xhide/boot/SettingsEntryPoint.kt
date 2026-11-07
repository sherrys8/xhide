package dev.sherry.xhide.boot

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.tencent.mm.ui.LauncherUI
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.hookAfter
import dev.sherry.xhide.ui.showDiagnostics
import java.lang.reflect.Method

/**
 * The settings UI has to be drawn inside WeChat's process, because the hidden-contacts list and
 * every surface switch live in WeChat's private filesDir. Reaching it is a round trip: the module's
 * own launcher activity starts LauncherUI carrying an extra, and these hooks pick it up.
 */
object SettingsEntryPoint {

    private const val TAG = "SettingsEntryPoint"

    const val EXTRA_OPEN_SETTINGS = "dev.sherry.xhide.action.OPEN_SETTINGS"

    private var installed = false

    fun install() {
        if (installed) return
        installed = true

        val targets = mutableListOf<String>()
        LauncherUI::class.java.let { launcher ->
            launcher.declaredMethodOrNull("onCreate", Bundle::class.java)?.let {
                targets += hookLabel("onCreate", it)
            }
            launcher.declaredMethodOrNull("onNewIntent", Intent::class.java)?.let {
                targets += hookLabel("onNewIntent", it)
            }
        }

        BootReport.settingsEntryHooks = targets
        if (targets.isEmpty()) {
            Logger.e(TAG, "LauncherUI exposes neither onCreate nor onNewIntent to hook")
        }
    }

    private fun hookLabel(name: String, method: Method): String {
        val ok = runCatching {
            method.hookAfter { param -> maybeOpen(param.thisObject as? Activity) }
        }.isSuccess
        Logger.d(TAG, "$name hook installed=$ok")
        return "$name=${if (ok) "已挂" else "挂载失败"}"
    }

    private fun maybeOpen(activity: Activity?) {
        val extra = activity?.intent ?: return
        if (!extra.hasExtra(EXTRA_OPEN_SETTINGS)) return
        extra.removeExtra(EXTRA_OPEN_SETTINGS)
        runCatching { showDiagnostics(activity) }
            .onFailure { Logger.e(TAG, "diagnostics dialog failed", it) }
    }

    private fun Class<*>.declaredMethodOrNull(name: String, vararg types: Class<*>): Method? =
        declaredMethods.firstOrNull { it.name == name && it.parameterTypes.contentEquals(types) }
}
