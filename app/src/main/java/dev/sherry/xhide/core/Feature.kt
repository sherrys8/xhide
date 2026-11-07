package dev.sherry.xhide.core

/**
 * One installable unit of behaviour. A feature's technicalId doubles as its switch key, exactly as
 * it does in WcS: renaming it silently drops the user's saved state.
 */
abstract class Feature(
    val technicalId: String,
    val processes: Set<ProcessKind> = setOf(ProcessKind.MAIN),
) : DexOwner {

    internal val delegates = mutableListOf<BaseDexDelegate>()
    private val hooks = mutableListOf<HookHandle>()

    var isActive = false
        private set

    var failure: String? = null
        private set

    open val defaultEnabled: Boolean get() = false

    val isEnabled: Boolean get() = Prefs.getBool(technicalId, defaultEnabled)

    abstract fun install()

    open fun uninstall() {
        hooks.forEach { handle -> if (handle.isActive) handle.unhook() }
        hooks.clear()
    }

    final override val ownerName: String get() = technicalId

    final override fun registerDexDelegate(delegate: BaseDexDelegate) {
        delegates += delegate
    }

    /**
     * Hooks are only removed for what was installed here; a listener registered into another
     * subsystem stays alive and must self-check [isActive]. Deletion is deliberately incomplete.
     */
    protected fun track(handle: HookHandle): HookHandle = handle.also { hooks += it }

    internal fun start() {
        if (isActive) return
        if (delegates.any { it.isStrictFailure }) {
            failure = delegates.first { it.isStrictFailure }.let { "${it.key}: ${it.diagnostic.message}" }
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

    internal fun setEnabled(enabled: Boolean) {
        Prefs.putBool(technicalId, enabled)
        if (enabled) start() else stop()
    }

    internal fun appliesToCurrentProcess(): Boolean = ProcessType.currentKind in processes
}
