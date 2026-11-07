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
        val (issues, expected) = DexResolve.diagnostics(applicable)
            .partition { (_, status) -> status != DexStatus.EXPECTED_FAILURE }
        issues.forEach { Logger.w(TAG, "dex: $it") }
        expected.forEach { Logger.d(TAG, "dex (expected): $it") }

        val services = Registry.SERVICES.filter { it.appliesToCurrentProcess() }
        services.forEach { it.start() }

        val features = Registry.FEATURES.filter { it.appliesToCurrentProcess() }
        features.filter { it.isEnabled }.forEach { it.start() }

        Logger.i(
            TAG,
            "services=${services.count { it.installed }}/${services.size} " +
                "features=${features.count { it.isActive }}/${features.size} " +
                "dexIssues=${issues.size} dexExpected=${expected.size}"
        )
    }

    /** What the diagnostics area shows: unresolved members plus anything that refused to start. */
    fun diagnostics(): List<String> = buildList<String> {
        DexResolve.diagnostics(Registry.ALL)
            .filter { (_, status) -> status != DexStatus.EXPECTED_FAILURE }
            .forEach { (issue, _) -> add("Dex $issue") }
        Registry.SERVICES.filter { it.appliesToCurrentProcess() && it.failure != null }
            .forEach { add("${it.ownerName}: ${it.failure}") }
        Registry.FEATURES.filter { it.appliesToCurrentProcess() && it.failure != null }
            .forEach { add("${it.technicalId}: ${it.failure}") }
    }

    /**
     * Opt-in surfaces that degraded by design (allowFailure delegates with no match on this host).
     * They are not errors: the surface in question is missing, everything else keeps working.
     */
    fun expectedDiagnostics(): List<String> = DexResolve.diagnostics(Registry.ALL)
        .filter { (_, status) -> status == DexStatus.EXPECTED_FAILURE }
        .map { (issue, _) -> issue }
}
