package dev.sherry.xhide.boot

import android.content.Context
import com.tencent.mmkv.MMKV
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Prefs
import java.io.File

/**
 * WeChat's process cannot use System.loadLibrary for the module's native code, because the library
 * search path belongs to the host APK. Every library is therefore loaded from the module's own
 * extracted lib directory by absolute path.
 */
object NativeLibraries {

    private const val TAG = "NativeLibraries"

    private val loaded = mutableSetOf<String>()

    private var libDir: File? = null

    val status: String
        get() = loaded.joinToString(",")

    fun init(hostContext: Context) {
        val directory = HostInfo.moduleNativeLibDir()
        libDir = directory
        if (!directory.isDirectory) {
            Logger.e(TAG, "native library directory is missing: $directory")
            return
        }

        load("dexkit")

        val mmkvDir = File(hostContext.filesDir, "mmkv").also { it.mkdirs() }
        MMKV.initialize(hostContext, mmkvDir.absolutePath, MMKV.LibLoader { name -> load(name) })
        MMKV.mmkvWithID(Prefs.NAME, MMKV.MULTI_PROCESS_MODE)
        Logger.i(TAG, "mmkv root=$mmkvDir libs=${loaded.joinToString(",")}")
    }

    private fun load(name: String): Boolean {
        if (name in loaded) return true
        val directory = libDir ?: return false
        val file = File(directory, "lib$name.so")
        return runCatching {
            System.load(file.absolutePath)
            loaded += name
        }.onFailure { Logger.e(TAG, "failed to load $file", it) }.isSuccess
    }
}
