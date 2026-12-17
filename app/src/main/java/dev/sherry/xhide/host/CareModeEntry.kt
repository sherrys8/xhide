package dev.sherry.xhide.host

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import dev.sherry.xhide.boot.HybridClassLoader
import dev.sherry.xhide.boot.SettingsEntryPoint
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Service
import dev.sherry.xhide.core.hookAfter

/**
 * Hidden entry: long-press 「开启」 on the 关怀模式 intro page to open the settings drawer.
 *
 * Same reasoning as xfhide's M8 entry: the settings page row competes with WcS's own settings
 * item for the same slot whenever both modules are installed, so this module borrows a host page
 * that is cold and stable instead. WeChat 8.0.76 exposes `SettingsCareModeIntro` with two native
 * `Button`s (`d` 开启 / `e` 关闭) that only carry OnClickListener; the long-click slot is empty.
 * Attaching there adds no visible control and touches no host text or click behaviour.
 *
 * The hooks match by method name on a class whose name is a plain setting-page constant, not by
 * obfuscated field names: `d`/`e` are single letters that may be renamed or reordered in a later
 * host version, while “every Button on this page” is a stable semantic. Both `initView` and
 * `onResume` are hooked because the former builds the views once and the latter fires every time
 * the page returns to the foreground; attaching listeners is idempotent, so hooking both is safe.
 *
 * Always installed, never switchable: a Service with no pref key, matching xfhide.
 */
object CareModeEntry : Service() {

    private const val TAG = "CareModeEntry"

    /** 8.0.76: SettingGroupCareModeItem.V7() points at `.ui.setting.SettingsCareModeIntro`. */
    private const val ACTIVITY = "com.tencent.mm.plugin.setting.ui.setting.SettingsCareModeIntro"

    override val ownerName: String get() = TAG

    override fun install() {
        val activity = runCatching { Class.forName(ACTIVITY, false, HybridClassLoader) }.getOrNull()
        if (activity == null) {
            Logger.w(TAG, "关怀模式页不存在，隐藏入口不可用（不影响其它功能）")
            return
        }

        // initView builds the views; onResume runs every time the page resumes. Both are safe.
        var hooked = 0
        listOf("initView", "onResume").forEach { name ->
            val method = runCatching { activity.getDeclaredMethod(name) }.getOrNull()
            if (method == null) {
                Logger.w(TAG, "$name 未找到，跳过")
                return@forEach
            }
            method.hookAfter { attach(thisObject as? Activity ?: return@hookAfter) }
            hooked++
        }

        if (hooked == 0) {
            Logger.w(TAG, "关怀模式页的钩子一个都没挂上")
        } else {
            Logger.i(TAG, "care mode long-press entry installed (hooks=$hooked)")
        }
    }

    private fun attach(activity: Activity) {
        val root = runCatching { activity.window?.decorView }.getOrNull() ?: return
        val buttons = ArrayList<Button>(4)
        runCatching { collect(root, buttons) }
            .onFailure { Logger.e(TAG, "view walk failed", it) }

        buttons.forEach { button ->
            button.setOnLongClickListener {
                Logger.i(TAG, "long press → 打开密友设置 (${button.javaClass.simpleName})")
                SettingsEntryPoint.showSettings(activity)
                true
            }
        }
    }

    private fun collect(view: View, out: MutableList<Button>) {
        when (view) {
            is Button -> out.add(view)
            is ViewGroup -> for (index in 0 until view.childCount) {
                view.getChildAt(index)?.let { child -> collect(child, out) }
            }
        }
    }
}
