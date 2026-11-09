package dev.sherry.xhide.boot

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import com.tencent.mm.ui.LauncherUI
import dev.sherrys8.reflekt.reflekt
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Prefs
import dev.sherry.xhide.core.baseActivity
import dev.sherry.xhide.core.hookBefore
import dev.sherry.xhide.feature.showHideContactsSettings
import dev.sherry.xhide.host.InputBar

/**
 * The settings UI has to be drawn inside WeChat's process, because the hidden-contacts list and
 * every surface switch live in WeChat's private filesDir. Reaching it is a round trip: the module's
 * launcher activity starts LauncherUI carrying an extra, and these hooks pick it up.
 *
 * The typed command lives here rather than in [dev.sherry.xhide.feature.HideContacts] on purpose:
 * a feature only installs while it is enabled, and the entry has to keep working when 密友 is off —
 * otherwise the only way to turn it back on would be the module app.
 */
object SettingsEntryPoint {

    private const val TAG = "SettingsEntryPoint"

    const val EXTRA_OPEN_SETTINGS = "dev.sherry.xhide.action.OPEN_SETTINGS"

    const val DEFAULT_SETTINGS_COMMAND = "#set"

    private var settingsCommand by Prefs.prefOption("hide_settings_command", DEFAULT_SETTINGS_COMMAND)

    private val effectiveSettingsCommand: String
        get() = settingsCommand.trim().ifEmpty { DEFAULT_SETTINGS_COMMAND }

    private var installed = false

    /**
     * On a cold start the extra arrives while LauncherUI is still being created, and WeChat may
     * replace that instance immediately afterwards — showing a dialog against its window token then
     * dies with BadTokenException. The request is parked and served on the next resume, which is
     * also the first moment the host's resources and theme are guaranteed ready.
     */
    private var pendingOpen = false

    private var shownDialog: Dialog? = null

    private val inputCommands = InputBar.Listener { footer, text ->
        if (text.trim() == effectiveSettingsCommand) {
            val activity = (footer as View).context.baseActivity
            if (activity != null) {
                InputBar.clearText(footer)
                showSettings(activity)
            }
        }
    }

    private val resumeCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            if (activity is LauncherUI) drain(activity)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    fun install() {
        if (installed) return
        installed = true

        val hooked = mutableListOf<String>()

        LauncherUI::class.reflekt().apply {
            firstMethodOrNull { name = "onCreate" }?.let { onCreate ->
                hooked += "onCreate"
                onCreate.self.hookBefore {
                    val activity = thisObject as Activity
                    if (consume(activity.intent)) pendingOpen = true
                    if (activity is LauncherUI) drain(activity)
                }
            }

            firstMethodOrNull { name = "onNewIntent" }?.let { onNewIntent ->
                hooked += "onNewIntent"
                onNewIntent.self.hookBefore {
                    val activity = thisObject as Activity
                    // LauncherUI is singleTop: the new intent is in args[0] and getIntent() is still
                    // the previous one at this point.
                    val intent = args.getOrNull(0) as? Intent ?: return@hookBefore
                    if (consume(intent)) pendingOpen = true
                    if (activity is LauncherUI) drain(activity)
                }
            }
        }

        HostInfo.application.registerActivityLifecycleCallbacks(resumeCallbacks)
        InputBar.addListener(inputCommands)

        BootReport.settingsEntryHooks = hooked
        if (hooked.isEmpty()) {
            Logger.e(TAG, "LauncherUI declares neither onCreate nor onNewIntent; settings cannot be opened")
        }
    }

    private fun consume(intent: Intent?): Boolean {
        if (intent == null || !intent.hasExtra(EXTRA_OPEN_SETTINGS)) return false
        // Consume it, or every later onNewIntent would pop the settings again.
        intent.removeExtra(EXTRA_OPEN_SETTINGS)
        return true
    }

    private fun drain(activity: LauncherUI) {
        if (!pendingOpen) return
        if (activity.isFinishing) return
        pendingOpen = false
        // Worth a line: without it "the extra never reached a hook" and "the dialog was drawn behind
        // another WeChat page" look identical from the log.
        Logger.i(TAG, "opening settings over ${activity.javaClass.simpleName}")
        showSettings(activity)
    }

    /** One settings dialog at a time: two entry points firing in a row must not stack two of them. */
    fun showSettings(activity: Activity) {
        runCatching { shownDialog?.dismiss() }
        shownDialog = null
        runCatching { showHideContactsSettings(activity) }
            .onSuccess { dialog -> shownDialog = dialog }
            .onFailure { Logger.e(TAG, "settings dialog failed", it) }
    }
}
