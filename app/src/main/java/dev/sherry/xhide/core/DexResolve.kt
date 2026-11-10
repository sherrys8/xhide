package dev.sherry.xhide.core

/**
 * Host members are DexKit-resolved once per WeChat build and then restored by descriptor. A matcher
 * edit does not change the WeChat version, so [SCHEMA] has to be bumped together with any matcher
 * change; forgetting it leaves stale descriptors cached until WeChat updates.
 */
object DexResolve {

    /** 2: 新增 `MvvmList.e(List)` 快照装配点（朋友圈动态过滤）。 */
    const val SCHEMA = 2

    private const val STAMP_KEY = "dex.stamp"
    private const val INDEX_KEY = "dex.index"
    private const val KEY_PREFIX = "dex."
    private const val TAG = "DexResolve"

    private val stamp: String
        get() = "${HostInfo.versionName}/${HostInfo.versionCode}/$SCHEMA"

    fun resolve(owners: List<DexOwner>, onProgress: ((BaseDexDelegate) -> Unit)? = null) {
        val delegates = owners.filter { it.appliesToCurrentProcess() }
            .flatMap { it.dexDelegates }
            .filter { !it.isResolved }
        if (delegates.isEmpty()) return

        runCatching {
            Dex.use { bridge ->
                delegates.forEach { delegate ->
                    val key = cacheKeyFor(delegate)
                    val cached = Prefs.getString(key, "")
                    if (cached.isNotEmpty() && restoreFromCache(delegate, cached)) {
                        onProgress?.invoke(delegate)
                        return@forEach
                    }

                    val found = delegate.resolve(bridge) ?: return@forEach
                    Prefs.putString(key, found)
                    Prefs.putStringSet(INDEX_KEY, Prefs.getStringSet(INDEX_KEY, emptySet()) + key)
                    onProgress?.invoke(delegate)
                }
            }
        }.onFailure { error ->
            Logger.e(TAG, "dex resolution crashed", error)
            delegates.filter { !it.isResolved }.forEach { delegate ->
                delegate.markResolutionCrashed(error)
                onProgress?.invoke(delegate)
            }
        }
    }

    /**
     * Every unresolved delegate with its status. EXPECTED_FAILURE means an allowFailure delegate
     * whose surface degrades gracefully — the diagnostics UI renders those subdued, not as errors.
     */
    fun diagnostics(owners: List<DexOwner>): List<Pair<String, DexStatus>> = owners.flatMap { owner ->
        owner.dexDelegates
            .filter { it.diagnostic.status != DexStatus.SUCCESS }
            .map { "${owner.ownerName}.${it.key}: ${it.diagnostic.message.orEmpty()}" to it.diagnostic.status }
    }

    /** True when the persisted stamp differs from the current build+SCHEMA: a from-scratch
     *  resolution is required before features can install. */
    fun isStale(): Boolean = Prefs.getString(STAMP_KEY, "") != stamp

    /** Written only when a from-scratch resolution finishes, so 稍后 keeps asking next launch. */
    fun commitStamp() {
        Logger.i(TAG, "committing dex stamp: $stamp")
        Prefs.putString(STAMP_KEY, stamp)
    }

    /** Drop the whole resolution record so the next launch re-resolves from scratch, with the
     *  progress dialog. The settings sheet's 清除解析 is the only caller. */
    fun clearCache() {
        Prefs.getStringSet(INDEX_KEY, emptySet()).forEach { Prefs.remove(it) }
        Prefs.putStringSet(INDEX_KEY, emptySet())
        Prefs.putString(STAMP_KEY, "")
    }

    private fun restoreFromCache(delegate: BaseDexDelegate, descriptor: String): Boolean = runCatching {
        delegate.restore(descriptor)
        true
    }.getOrDefault(false)

    private fun cacheKeyFor(delegate: BaseDexDelegate): String =
        "$KEY_PREFIX${delegate.owner.ownerName}.${delegate.cacheKey}"
}

private fun BaseDexDelegate.markResolutionCrashed(error: Throwable) {
    diagnostic = DexDiagnostic(
        DexStatus.UNEXPECTED_FAILURE,
        message = "${error::class.java.simpleName}: ${error.message}",
    )
}
