package dev.sherry.xhide.boot

/**
 * Resolution order: boot, then the module loader's original parent, then the module dex itself,
 * then the host dex. The module APK names host classes only through compileOnly stubs, so a plain
 * module loader cannot resolve the host classes it was compiled against.
 */
object HybridClassLoader : ClassLoader(Loaders.BOOT) {

    lateinit var moduleClassLoader: ClassLoader
    lateinit var moduleParentClassLoader: ClassLoader
    var hostClassLoader: ClassLoader? = null

    // Bypasses parent delegation on purpose: this loader is installed as the module loader's parent,
    // so delegating through it again would recurse.
    private val findClassMethod: java.lang.reflect.Method =
        ClassLoader::class.java.getDeclaredMethod("findClass", String::class.java)
            .apply { isAccessible = true }

    override fun findClass(name: String): Class<*> {
        runCatching { Loaders.BOOT.loadClass(name) }.getOrNull()?.let { return it }

        if (::moduleParentClassLoader.isInitialized) {
            runCatching { moduleParentClassLoader.loadClass(name) }.getOrNull()?.let { return it }
        }

        if (::moduleClassLoader.isInitialized) {
            runCatching { findClassMethod.invoke(moduleClassLoader, name) as Class<*> }
                .getOrNull()?.let { return it }
        }

        hostClassLoader?.let { host ->
            runCatching { host.loadClass(name) }.getOrNull()?.let { return it }
        }

        throw ClassNotFoundException(name)
    }
}
