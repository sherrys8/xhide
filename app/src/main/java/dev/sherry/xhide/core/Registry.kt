package dev.sherry.xhide.core

import dev.sherry.xhide.feature.HideContacts
import dev.sherry.xhide.feature.HideContactsNotifications
import dev.sherry.xhide.host.CareModeEntry
import dev.sherry.xhide.host.Conversation
import dev.sherry.xhide.host.Database
import dev.sherry.xhide.host.InputBar
import dev.sherry.xhide.host.SettingsPage

/** Everything this module installs, in the order the boot sequence needs it. */
object Registry {

    /** Host bridges: always installed, no user switch, and features may rely on them being ready. */
    val SERVICES: List<Service> = listOf(Database, Conversation, InputBar, SettingsPage, CareModeEntry)

    /** User-facing behaviour, each with its own switch. */
    val FEATURES: List<Feature> = listOf(HideContacts, HideContactsNotifications)

    val ALL: List<DexOwner> get() = SERVICES + FEATURES
}
