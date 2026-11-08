package dev.sherry.xhide.core

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Recovery path for a hidden launcher icon: the desktop alias is disabled, so the app may have no
 * visible entry anywhere (应用信息 without 打开, LSPosed shortcut dead). The WeChat settings sheet
 * sends this explicit broadcast and the module re-enables its own alias — cross-package component
 * writes are not allowed, so the flip has to happen inside the module's own process.
 */
class IconRestoreReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        android.util.Log.i("xhide/App", "SHOW_ICON received, re-enabling launcher components")
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context.packageName, ALIAS),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context.packageName, MAIN_ACTIVITY),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    companion object {
        const val ACTION = "dev.sherry.xhide.SHOW_ICON"
        const val ALIAS = "dev.sherry.xhide.LauncherAlias"
        const val MAIN_ACTIVITY = "dev.sherry.xhide.ui.MainActivity"
    }
}