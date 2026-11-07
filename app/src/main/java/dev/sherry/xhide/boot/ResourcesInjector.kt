package dev.sherry.xhide.boot

import android.content.res.AssetManager
import android.content.res.Resources
import android.content.res.loader.ResourcesLoader
import android.content.res.loader.ResourcesProvider
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.TypedValue
import dev.sherry.xhide.R
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.Logger
import java.io.File

/**
 * Makes module resources resolvable from WeChat's Resources so the settings UI can be drawn inside
 * the host process. Requires the 0x69 package id: host ids own 0x7f and would win the lookup.
 */
object ResourcesInjector {

    private const val TAG = "ResourcesInjector"
    private const val UNREGISTERED_RESOURCES_ERROR =
        "Cannot modify resource loaders of ResourcesImpl not registered with ResourcesManager"

    fun injectModuleRes(resources: Resources?) {
        resources ?: return
        if (hasModuleRes(resources)) return

        val moduleFile = File(HostInfo.modulePath)
        runCatching { inject(resources, moduleFile) }
            .onFailure {
                Logger.e(
                    TAG,
                    "module resource injection failed: path=${moduleFile.absolutePath}, " +
                        "exists=${moduleFile.exists()}, readable=${moduleFile.canRead()}, " +
                        "length=${moduleFile.length()}",
                    it,
                )
            }

        Logger.i(TAG, if (hasModuleRes(resources)) "module resources injected" else "module resources unavailable")
    }

    fun hasModuleRes(resources: Resources): Boolean = try {
        resources.getValue(R.string.res_inject_success, TypedValue(), true)
        true
    } catch (_: Resources.NotFoundException) {
        false
    }

    private fun inject(resources: Resources, apk: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            addAssetPath(resources, apk)
            return
        }
        ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            val loader = ResourcesLoader().apply { addProvider(ResourcesProvider.loadFromApk(descriptor)) }
            try {
                resources.addLoaders(loader)
            } catch (error: IllegalArgumentException) {
                if (error.message != UNREGISTERED_RESOURCES_ERROR) throw error
                addAssetPath(resources, apk)
            }
        }
    }

    @Suppress("PrivateApi", "DiscouragedPrivateApi")
    private fun addAssetPath(resources: Resources, apk: File) {
        val addAssetPath = AssetManager::class.java
            .getDeclaredMethod("addAssetPath", String::class.java)
            .apply { isAccessible = true }
        val cookie = addAssetPath.invoke(resources.assets, apk.absolutePath) as Int
        require(cookie != 0) { "AssetManager rejected ${apk.absolutePath}" }
    }
}
