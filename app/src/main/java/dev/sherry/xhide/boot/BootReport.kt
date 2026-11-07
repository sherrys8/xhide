package dev.sherry.xhide.boot

/** What startup learned about this process, shown verbatim on the diagnostics screen. */
object BootReport {

    var processName: String = "-"
    var processKind: String = "-"
    var wechatVersion: String = "-"
    var modulePath: String = "-"
    var hiddenApiExempted: Boolean = false
    var nativeLibraries: String = "-"
    var resourcesInjected: Boolean = false
    var dexBridgeMatches: Int = -1
    var settingsEntryHooks: List<String> = emptyList()
    var failure: String? = null
}
