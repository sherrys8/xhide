package dev.sherry.xhide.boot

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.tencent.mm.ui.LauncherUI
import dev.ujhhgtg.reflekt.reflekt
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.hookBefore
import dev.sherry.xhide.feature.showHideContactsSettings

/**
 * The settings UI has to be drawn inside WeChat's process, because the hidden-contacts list and
 * every surface switch live in WeChat's private filesDir. Reaching it is a round trip: the module's
 * launcher activity starts LauncherUI carrying an extra, and these hooks pick it up.
 */
object SettingsEntryPoint {

    private const val TAG = "SettingsEntryPoint"

    const val EXTRA_OPEN_SETTINGS = "dev.sherry.xhide.action.OPEN_SETTINGS"

    private const val OPEN_DELAY_MS = 500L

    private val mainHandler = Handler(Looper.getMainLooper())

    private var installed = false

    fun install() {
        if (installed) return
        installed = true

        val hooked = mutableListOf<String>()

        LauncherUI::class.reflekt().apply {
            firstMethodOrNull { name = "onCreate" }?.let { onCreate ->
                hooked += "onCreate"
                onCreate.self.hookBefore {
                    val activity = thisObject as Activity
                    val intent = activity.intent ?: return@hookBefore
                    if (!consumeExtra(intent)) return@hookBefore
                    // 宿主资源与主题要到 onCreate 真正跑起来之后才可用，立刻弹会画不出来
                    mainHandler.postDelayed({ open(activity) }, OPEN_DELAY_MS)
                }
            }

            firstMethodOrNull { name = "onNewIntent" }?.let { onNewIntent ->
                hooked += "onNewIntent"
                onNewIntent.self.hookBefore {
                    val activity = thisObject as Activity
                    // LauncherUI 是 singleTop：新 Intent 在 args[0]，此刻 getIntent() 还是旧的那一个
                    val intent = args.getOrNull(0) as? Intent ?: return@hookBefore
                    if (!consumeExtra(intent)) return@hookBefore
                    open(activity)
                }
            }
        }

        BootReport.settingsEntryHooks = hooked
        if (hooked.isEmpty()) {
            Logger.e(TAG, "LauncherUI declares neither onCreate nor onNewIntent; settings cannot be opened")
        }
    }

    private fun consumeExtra(intent: Intent): Boolean {
        if (!intent.hasExtra(EXTRA_OPEN_SETTINGS)) return false
        // 不消费掉的话，之后每次 onNewIntent 都会重新弹一次
        intent.removeExtra(EXTRA_OPEN_SETTINGS)
        return true
    }

    private fun open(activity: Activity) {
        runCatching { showHideContactsSettings(activity) }
            .onFailure { Logger.e(TAG, "diagnostics dialog failed", it) }
    }
}
