package dev.sherry.xhide.boot

import androidx.annotation.Keep
import dev.sherry.xhide.core.HostPackage
import dev.sherry.xhide.core.Hooks
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

/**
 * libxposed entry (the `standard` entry point WcS also ships as its main one). LSPosed 2.x only
 * registers modules carrying META-INF/xposed metadata, so a legacy assets/xposed_init entry is
 * invisible to it: the module never reaches its list, let alone the target process.
 */
@Keep
class Entry : XposedModule() {

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        Hooks.init(this)
        BootReport.framework = "$frameworkName $frameworkVersion (api $apiVersion)"
        BootReport.modulePath = moduleApplicationInfo.sourceDir
    }

    override fun onPackageReady(param: PackageReadyParam) {
        if (param.packageName != HostPackage) return
        // A second, non-first package shares the process; hooking it twice would double every rewrite.
        if (!param.isFirstPackage) return
        Startup.attach(param.classLoader, moduleApplicationInfo.sourceDir)
    }
}
