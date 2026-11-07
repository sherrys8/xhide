package dev.sherry.xhide.core

object Features {

    private const val TAG = "Features"

    /** P1 registers 隐藏联系人 here. */
    val ALL: List<Feature> = emptyList()

    fun boot() {
        val applicable = ALL.filter { it.appliesToCurrentProcess() }
        if (applicable.isEmpty()) {
            Logger.d(TAG, "no feature applies to process ${ProcessType.currentName}")
            return
        }

        DexResolve.resolve(applicable)
        DexResolve.diagnostics(applicable).forEach { Logger.w(TAG, "dex: $it") }

        applicable.filter { it.isEnabled }.forEach { it.start() }
        Logger.i(
            TAG,
            "features total=${applicable.size} active=${applicable.count { it.isActive }} " +
                "dexIssues=${DexResolve.diagnostics(applicable).size}"
        )
    }

    fun diagnostics(): List<String> = buildList {
        DexResolve.diagnostics(ALL).forEach { add("Dex $it") }
        ALL.filter { !it.appliesToCurrentProcess() }.forEach { add("${it.technicalId}: 当前进程不适用") }
        ALL.filter { it.appliesToCurrentProcess() && it.failure != null }
            .forEach { add("${it.technicalId}: ${it.failure}") }
    }
}
