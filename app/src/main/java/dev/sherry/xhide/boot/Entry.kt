package dev.sherry.xhide.boot

import androidx.annotation.Keep
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.sherry.xhide.core.HostPackage

/**
 * The module APK path only arrives through initZygote; resource injection needs it, so a framework
 * that skips that callback is a hard failure rather than a degraded start.
 */
@Keep
class Entry : IXposedHookLoadPackage, IXposedHookZygoteInit {

    companion object {
        private var modulePath: String? = null
    }

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        modulePath = startupParam.modulePath
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != HostPackage) return
        val path = requireNotNull(modulePath) { "initZygote did not run, module APK path is unknown" }
        Startup.attach(lpparam.classLoader, path)
    }
}
