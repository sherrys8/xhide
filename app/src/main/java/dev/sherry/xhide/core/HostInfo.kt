package dev.sherry.xhide.core

import android.annotation.SuppressLint
import android.app.Application
import android.content.pm.PackageInfo
import android.os.Build
import android.os.Process
import java.io.File

object HostInfo {

    lateinit var application: Application
        private set

    lateinit var modulePath: String
        private set

    val packageName: String get() = application.packageName

    val versionName: String by lazy { packageInfo.versionName ?: "unknown" }

    val versionCode: Long by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            deprecatedVersionCode()
        }
    }

    @SuppressLint("QueryPermissionsNeeded")
    @Suppress("DEPRECATION")
    private val packageInfo: PackageInfo by lazy {
        application.packageManager.getPackageInfo(packageName, 0)
    }

    @Suppress("DEPRECATION")
    private fun deprecatedVersionCode(): Long = packageInfo.versionCode.toLong()

    fun init(application: Application, modulePath: String) {
        this.application = application
        this.modulePath = modulePath
    }

    /** The installed module APK extracts its native libraries next to itself, and WeChat's process must load them by path. */
    fun moduleNativeLibDir(): File =
        File(File(modulePath).parentFile, "lib/${if (Process.is64Bit()) "arm64" else "arm"}")
}
