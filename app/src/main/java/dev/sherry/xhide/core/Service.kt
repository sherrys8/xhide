package dev.sherry.xhide.core

/**
 * A host bridge that is always installed and has no user switch: it exists so features can talk to
 * WeChat's database, conversations and input bar without each repeating the Dex lookup.
 */
abstract class Service(
    override val processes: Set<ProcessKind> = setOf(ProcessKind.MAIN),
) : DexOwner {

    override val dexDelegates = mutableListOf<BaseDexDelegate>()

    var installed = false
        private set

    var failure: String? = null
        private set

    abstract fun install()

    internal fun start() {
        if (installed) return
        val broken = dexDelegates.firstOrNull { it.isStrictFailure }
        if (broken != null) {
            failure = "${broken.key}: ${broken.diagnostic.message}"
            Logger.e(ownerName, "install skipped, strict dex delegate unresolved: $failure")
            return
        }
        runCatching { install() }
            .onFailure {
                failure = it.message ?: it::class.java.simpleName
                Logger.e(ownerName, "install failed", it)
            }
            .onSuccess { installed = true }
    }
}
