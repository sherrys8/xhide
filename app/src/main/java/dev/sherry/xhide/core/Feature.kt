package dev.sherry.xhide.core


/** One installable unit of user-facing behaviour, with a switch the user can flip. */
abstract class Feature(
    val technicalId: String,
    override val processes: Set<ProcessKind> = setOf(ProcessKind.MAIN),
) : DexOwner {

    override val dexDelegates = mutableListOf<BaseDexDelegate>()
    private val hooks = mutableListOf<HookHandle>()

    var isActive = false
        private set

    var failure: String? = null
        private set

    open val defaultEnabled: Boolean get() = false

    override val ownerName: String get() = technicalId

    val isEnabled: Boolean get() = Prefs.getBool(technicalId, defaultEnabled)

    abstract fun install()

    open fun uninstall() {
        hooks.forEach { handle -> if (handle.isActive) handle.unhook() }
        hooks.clear()
    }

    /**
     * Hooks are only removed for what was installed here; a listener registered into another
     * subsystem stays alive and must self-check [isActive]. Teardown is deliberately incomplete.
     *
     * Internal rather than protected: the per-surface installers are file-level extension functions
     * of the feature, and extensions have no access to protected members.
     */
    internal fun track(handle: HookHandle): HookHandle = handle.also { hooks += it }

    internal fun start() {
        if (isActive) return
        val broken = dexDelegates.firstOrNull { it.isStrictFailure }
        if (broken != null) {
            failure = "${broken.key}: ${broken.diagnostic.message}"
            Logger.e(technicalId, "startup aborted, strict dex delegate unresolved: $failure")
            return
        }
        runCatching { install() }
            .onFailure {
                failure = it.message ?: it::class.java.simpleName
                Logger.e(technicalId, "startup failed", it)
            }
            .onSuccess { isActive = true }
    }

    internal fun stop() {
        if (!isActive) return
        isActive = false
        runCatching { uninstall() }.onFailure { Logger.e(technicalId, "uninstall failed", it) }
    }

    fun setEnabled(enabled: Boolean) {
        Prefs.putBool(technicalId, enabled)
        if (enabled) start() else stop()
    }
}
