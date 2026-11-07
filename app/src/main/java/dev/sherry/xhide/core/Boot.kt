package dev.sherry.xhide.core

import dev.sherry.xhide.boot.BootReport
import dev.sherry.xhide.host.Database

object Boot {

    private const val TAG = "Boot"

    fun run() {
        val applicable = Registry.ALL.filter { it.appliesToCurrentProcess() }
        if (applicable.isEmpty()) {
            Logger.d(TAG, "nothing to install in process ${ProcessType.currentName}")
            return
        }

        DexResolve.resolve(applicable)
        BootReport.dexBridgeMatches = if (Database.methodSqliteWrapperRawQuery.isResolved) 1 else 0
        val issues = DexResolve.diagnostics(applicable)
        issues.forEach { Logger.w(TAG, "dex: $it") }

        val services = Registry.SERVICES.filter { it.appliesToCurrentProcess() }
        services.forEach { it.start() }

        val features = Registry.FEATURES.filter { it.appliesToCurrentProcess() }
        features.filter { it.isEnabled }.forEach { it.start() }

        Logger.i(
            TAG,
            "services=${services.count { it.installed }}/${services.size} " +
                "features=${features.count { it.isActive }}/${features.size} dexIssues=${issues.size}"
        )
    }

    /** What the diagnostics area shows: unresolved members plus anything that refused to start. */
    fun diagnostics(): List<String> = buildList<String> {
        DexResolve.diagnostics(Registry.ALL).forEach { add("Dex $it") }
        Registry.SERVICES.filter { it.appliesToCurrentProcess() && it.failure != null }
            .forEach { add("${it.ownerName}: ${it.failure}") }
        Registry.FEATURES.filter { it.appliesToCurrentProcess() && it.failure != null }
            .forEach { add("${it.technicalId}: ${it.failure}") }
    }
}
