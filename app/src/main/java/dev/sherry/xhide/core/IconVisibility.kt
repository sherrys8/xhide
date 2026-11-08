package dev.sherry.xhide.core

import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * Desktop-icon visibility. The recovery path must work while the app is stopped with no launcher
 * component: a broadcast from another app (WeChat's settings sheet) is silently dropped by OEM
 * auto-start control — proven on device, the receiver never ran — while touching a ContentProvider
 * always starts the owning process. So the sheet calls into this provider, which flips components
 * inside its own package where that is allowed.
 */
object IconVisibility {
    const val AUTHORITY = "dev.sherry.xhide.icon"
    const val METHOD_SHOW = "show"
    const val ALIAS = "dev.sherry.xhide.LauncherAlias"
    const val MAIN_ACTIVITY = "dev.sherry.xhide.ui.MainActivity"

    fun setEnabled(context: Context, enabled: Boolean) {
        val pm = context.packageManager
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        runCatching {
            // OEM launcher shortcuts cache the concrete MainActivity component, so hiding flips
            // both; DONT_KILL_APP keeps the settings page alive through the tap.
            pm.setComponentEnabledSetting(ComponentName(context.packageName, MAIN_ACTIVITY), state, PackageManager.DONT_KILL_APP)
            pm.setComponentEnabledSetting(ComponentName(context.packageName, ALIAS), state, PackageManager.DONT_KILL_APP)
        }.onFailure { android.util.Log.w("xhide/App", "icon toggle threw", it) }
        android.util.Log.i(
            "xhide/App",
            "icon setEnabled=$enabled readback alias=" +
                pm.getComponentEnabledSetting(ComponentName(context.packageName, ALIAS)),
        )
    }

    fun isHidden(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(ComponentName(context.packageName, ALIAS)) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
}

class IconProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (method == IconVisibility.METHOD_SHOW) {
            context?.let { IconVisibility.setEnabled(it, true) }
        }
        return Bundle()
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}