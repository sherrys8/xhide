package dev.sherry.xhide.boot

import android.app.Application
import android.content.Context
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.reflekt.utils.ReflectionClassLoader
import dev.ujhhgtg.reflekt.utils.toClass
import dev.sherry.xhide.R
import dev.sherry.xhide.core.Dex
import dev.sherry.xhide.core.Features
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.ProcessType
import dev.sherry.xhide.core.hookAfter
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Modifier

/**
 * Waits until the host Application exists before doing anything: prefs, resources and hooks all need
 * a real context, and WeChat's own Application.onCreate is the earliest point where one is safe.
 */
object Startup {

    private const val TAG = "Startup"

    private val lock = Any()

    @Volatile
    private var initialized = false

    fun attach(initialClassLoader: ClassLoader, modulePath: String) {
        HybridClassLoader.moduleClassLoader = Loaders.MODULE
        HybridClassLoader.moduleParentClassLoader = Loaders.MODULE.parent ?: Loaders.BOOT

        runCatching {
            Loaders.MODULE.reflekt().firstField { name = "parent"; superclass() }.set(HybridClassLoader)
        }.onFailure {
            Logger.e(TAG, "cannot redirect the module class loader, host classes will not resolve", it)
            return
        }

        "com.tencent.mm.app.Application".toClass(initialClassLoader).reflekt()
            .firstMethod { name = "attachBaseContext" }
            .self.hookAfter {
                val hostClassLoader = (thisObject as Context).classLoader

                "android.app.Instrumentation".toClass(hostClassLoader).reflekt()
                    .firstMethod { name = "callApplicationOnCreate" }
                    .self.hookAfter {
                        val application = args[0] as Application
                        runCatching { startup(application, modulePath, hostClassLoader) }
                            .onFailure { Logger.e(TAG, "startup failed", it) }
                    }
            }
    }

    private fun startup(application: Application, modulePath: String, hostClassLoader: ClassLoader) =
        synchronized(lock) {
            if (initialized) return@synchronized

            HybridClassLoader.hostClassLoader = hostClassLoader
            ReflectionClassLoader.value = hostClassLoader

            if (R.string.res_inject_success ushr 24 == 0x7f) {
                throw AssertionError("module resource package id must not be 0x7f")
            }

            runCatching { HiddenApiBypass.setHiddenApiExemptions("L") }
                .onSuccess { BootReport.hiddenApiExempted = true }
                .onFailure { Logger.w(TAG, "hidden api exemption unavailable", it) }

            HostInfo.init(application, modulePath)
            BootReport.processName = ProcessType.currentName
            BootReport.processKind = ProcessType.currentKind.name
            BootReport.wechatVersion = "${HostInfo.versionName}(${HostInfo.versionCode})"
            BootReport.modulePath = modulePath
            Logger.i(
                TAG,
                "attached process=${BootReport.processName} wechat=${BootReport.wechatVersion} module=$modulePath"
            )

            runCatching { NativeLibraries.init(application) }
                .onFailure { Logger.e(TAG, "native initialization failed", it) }
            BootReport.nativeLibraries = NativeLibraries.status

            ResourcesInjector.injectModuleRes(application.resources)
            BootReport.resourcesInjected = ResourcesInjector.hasModuleRes(application.resources)
            verifyDexBridge()

            runCatching { SettingsEntryPoint.install() }
                .onFailure { Logger.e(TAG, "settings entry unavailable", it) }
            Features.boot()

            initialized = true
        }

    /**
     * Resolves the sqlite wrapper entry using WcS's verified anchor set. It proves the native DexKit
     * library, class-loader driven dex enumeration, and that the host anchors P2 depends on are all
     * still visible on this WeChat build.
     */
    private fun verifyDexBridge() {
        runCatching {
            val matches = Dex.use { bridge ->
                bridge.findMethod {
                    matcher {
                        modifiers = Modifier.PUBLIC
                        usingEqStrings("sql is null ", "DB IS CLOSED ! {%s}")
                        paramTypes("java.lang.String", "java.lang.String[]", "int")
                        returnType("android.database.Cursor")
                    }
                }.size
            }
            BootReport.dexBridgeMatches = matches
            Logger.i(TAG, "dex bridge ok, sqlite wrapper matches=$matches, native=${NativeLibraries.status}")
        }.onFailure {
            BootReport.failure = it.message ?: it::class.java.simpleName
            Logger.e(TAG, "dex bridge unavailable", it)
        }
    }
}
