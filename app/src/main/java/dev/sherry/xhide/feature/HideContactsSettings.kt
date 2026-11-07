package dev.sherry.xhide.feature

import android.app.Activity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sherry.xhide.R
import dev.sherry.xhide.boot.SettingsEntryPoint
import dev.sherry.xhide.core.Prefs
import dev.sherry.xhide.ui.Appearance
import dev.sherry.xhide.ui.CardLabel
import dev.sherry.xhide.ui.ContactPickerScreen
import dev.sherry.xhide.ui.DiagnosticsBlock
import dev.sherry.xhide.ui.GroupCard
import dev.sherry.xhide.ui.SheetCard
import dev.sherry.xhide.ui.SheetPane
import dev.sherry.xhide.ui.SheetScaffold
import dev.sherry.xhide.ui.SwitchRow
import dev.sherry.xhide.ui.TextEditRow
import dev.sherry.xhide.ui.ValueRow
import dev.sherry.xhide.ui.showComposeSheet

/**
 * V7 settings drawer, drawn inside WeChat's process: a 62% bottom sheet with five tabs
 * (状态 / 时机 / 隐藏面 / 定时 / 诊断). Rows that show a stored value keep it in local state and
 * write through on change — a row reading a preference delegate directly compiles but never repaints.
 */
fun showHideContactsSettings(activity: Activity) = showComposeSheet(activity) { dismiss ->
    HideContactsSettings(onClose = dismiss)
}

private enum class SettingsTab(val labelRes: Int) {
    STATE(R.string.tab_state),
    TIMING(R.string.tab_timing),
    SURFACES(R.string.tab_surfaces),
    SCHEDULE(R.string.tab_schedule),
    DIAGNOSTICS(R.string.tab_diagnostics),
}

@Composable
fun HideContactsSettings(onClose: () -> Unit) {
    var pickingList by remember { mutableStateOf(false) }
    val tabs = SettingsTab.entries.map { stringResource(it.labelRes) }

    if (pickingList) {
        ContactPickerScreen(onDone = { pickingList = false })
        return
    }

    SheetScaffold(
        title = stringResource(R.string.settings_title),
        tabs = tabs,
        onClose = onClose,
    ) { tab ->
        when (SettingsTab.entries[tab]) {
            SettingsTab.STATE -> StatePane(onPickList = { pickingList = true })
            SettingsTab.TIMING -> TimingPane()
            SettingsTab.SURFACES -> SurfacesPane()
            SettingsTab.SCHEDULE -> SchedulePane()
            SettingsTab.DIAGNOSTICS -> DiagnosticsPane()
        }
    }
}

/** 状态: the master switches, the list entry, and the 外观 sub-group that owns the two V7 toggles. */
@Composable
private fun StatePane(onPickList: () -> Unit) {
    SheetPane {
        SheetCard {
            SwitchRow(
                label = stringResource(R.string.settings_feature_switch),
                description = stringResource(R.string.settings_feature_switch_desc),
                initialChecked = HideContacts.isEnabled,
                onChange = { HideContacts.setEnabled(it) },
            )
            SwitchRow(
                label = stringResource(R.string.setting_settings_page_switch),
                description = stringResource(R.string.setting_settings_page_switch_desc),
                initialChecked = Prefs.getBool("hide_settings_page_entry", true),
                onChange = { Prefs.putBool("hide_settings_page_entry", it) },
            )
            ValueRow(
                label = stringResource(R.string.settings_hide_list),
                value = stringResource(R.string.settings_hide_list_value, HideContacts.hiddenContacts.size),
                onClick = onPickList,
            )
            StringRow(
                label = stringResource(R.string.setting_settings_command),
                key = "hide_settings_command",
                default = SettingsEntryPoint.DEFAULT_SETTINGS_COMMAND,
                placeholder = SettingsEntryPoint.DEFAULT_SETTINGS_COMMAND,
            )

            CardLabel(
                text = stringResource(R.string.settings_appearance_label),
                sub = stringResource(R.string.settings_appearance_sub),
            )
            SwitchRow(
                label = stringResource(R.string.setting_liquid_glass),
                description = stringResource(R.string.setting_liquid_glass_desc),
                initialChecked = Appearance.liquidGlass,
                badge = stringResource(
                    if (Appearance.liquidGlass) R.string.appearance_state_on else R.string.appearance_state_off
                ),
                onChange = { Appearance.setGlassEnabled(it) },
            )
            SwitchRow(
                label = stringResource(R.string.setting_monet_color),
                description = stringResource(R.string.setting_monet_color_desc),
                initialChecked = Appearance.monetColor,
                badge = stringResource(
                    if (Appearance.monetColor) {
                        R.string.appearance_follow_wallpaper
                    } else {
                        R.string.appearance_fixed_indigo
                    }
                ),
                onChange = { Appearance.setMonetEnabled(it) },
            )
            Text(
                stringResource(R.string.settings_entry_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

/** 时机: when hiding happens and how it is undone, split into two cards like the V7 mock. */
@Composable
private fun TimingPane() {
    SheetPane {
        SheetCard {
            SwitchRow(
                label = stringResource(R.string.setting_hide_on_leave),
                description = stringResource(R.string.setting_hide_on_leave_desc),
                initialChecked = HideContacts.hideOnLeave,
                onChange = { HideContacts.hideOnLeave = it },
            )
            NumberRow(
                label = stringResource(R.string.setting_hide_away_settle),
                key = "hide_away_settle_ms",
                default = 350,
            )
            SwitchRow(
                label = stringResource(R.string.setting_hide_on_lock),
                description = stringResource(R.string.setting_hide_on_lock_desc),
                initialChecked = HideContacts.hideOnLock,
                onChange = { HideContacts.hideOnLock = it },
            )
        }
        SheetCard {
            SwitchRow(
                label = stringResource(R.string.setting_gesture_long_press),
                initialChecked = HideContacts.gestureLongPressEnabled,
                onChange = { HideContacts.gestureLongPressEnabled = it },
            )
            NumberRow(
                label = stringResource(R.string.setting_long_press_ms),
                key = "hide_long_press_ms",
                default = 500,
            )
            SwitchRow(
                label = stringResource(R.string.setting_gesture_triple_tap),
                initialChecked = HideContacts.gestureTripleTapEnabled,
                onChange = { HideContacts.gestureTripleTapEnabled = it },
            )
            NumberRow(
                label = stringResource(R.string.setting_triple_tap_ms),
                key = "hide_triple_tap_ms",
                default = 500,
            )
            StringRow(
                label = stringResource(R.string.setting_show_command),
                key = "hide_show_command",
                default = HideContacts.DEFAULT_SHOW_COMMAND,
                placeholder = HideContacts.DEFAULT_SHOW_COMMAND,
            )
            StringRow(
                label = stringResource(R.string.setting_hide_command),
                key = "hide_hide_command",
                default = HideContacts.DEFAULT_HIDE_COMMAND,
                placeholder = HideContacts.DEFAULT_HIDE_COMMAND,
            )
            StringRow(
                label = stringResource(R.string.setting_show_hint),
                key = "hide_show_hint_text",
                default = "",
                placeholder = stringResource(R.string.setting_hint_placeholder),
            )
            StringRow(
                label = stringResource(R.string.setting_hide_hint),
                key = "hide_hide_hint_text",
                default = "",
                placeholder = stringResource(R.string.setting_hint_placeholder),
            )
        }
    }
}

/**
 * 隐藏面: one collapsible card per surface group. A revision counter is bumped on every flip so
 * the dot summary recomputes; the switches themselves read prefs fresh on each hook invocation.
 */
@Composable
private fun SurfacesPane() {
    var revision by remember { mutableStateOf(0) }

    SheetPane {
        SurfaceGroup.entries.forEach { group ->
            val surfaces = HideSurface.entries.filter { it.group == group }
            val dots = remember(revision, group) { surfaces.map { surfaceOn(it) } }
            GroupCard(
                title = stringResource(group.titleRes),
                dots = dots,
                initiallyOpen = group == SurfaceGroup.CONVERSATIONS || group == SurfaceGroup.CONTACTS,
            ) {
                surfaces.forEach { surface ->
                    SwitchRow(
                        label = stringResource(surface.labelRes),
                        description = surface.descriptionRes?.let { stringResource(it) },
                        initialChecked = surfaceOn(surface),
                        onChange = { enabled ->
                            setSurfaceOn(surface, enabled)
                            revision++
                        },
                    )
                    if (surface == HideSurface.VOIP) {
                        SwitchRow(
                            label = stringResource(R.string.setting_voip_auto_reject),
                            description = stringResource(R.string.setting_voip_auto_reject_desc),
                            initialChecked = HideContacts.autoRejectVoip,
                            onChange = { HideContacts.autoRejectVoip = it },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SchedulePane() {
    SheetPane { SchedulesSection() }
}

@Composable
private fun DiagnosticsPane() {
    SheetPane { DiagnosticsBlock(sheetStyle = true) }
}

@Composable
private fun SchedulesSection() {
    var schedules by remember { mutableStateOf(HideContactsSchedule.schedules) }

    SheetCard {
        if (schedules.isEmpty()) {
            Text(
                stringResource(R.string.schedule_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }

        schedules.forEach { schedule ->
            SwitchRow(
                label = scheduleTitle(schedule),
                initialChecked = schedule.enabled,
                onChange = { enabled ->
                    schedules = HideContactsSchedule.mutate { list ->
                        list.map { if (it.id == schedule.id) it.copy(enabled = enabled) else it }
                    }
                },
            )
            ValueRow(
                label = stringResource(R.string.schedule_delete),
                value = when (schedule.action) {
                    HideScheduleAction.SHOW -> stringResource(R.string.schedule_action_show)
                    HideScheduleAction.HIDE -> stringResource(R.string.schedule_action_hide)
                },
                onClick = {
                    schedules = HideContactsSchedule.mutate { list -> list.filterNot { it.id == schedule.id } }
                },
            )
        }

        TextEditRow(
            label = stringResource(R.string.schedule_action_show),
            current = "",
            placeholder = stringResource(R.string.schedule_time_placeholder),
            onSave = { input ->
                parseMinuteOfDay(input)?.let { minute ->
                    schedules = HideContactsSchedule.mutate { list ->
                        list + HideSchedule(
                            id = newHideScheduleId(),
                            action = HideScheduleAction.SHOW,
                            kind = HideScheduleKind.REPEATING,
                            minuteOfDay = minute,
                        )
                    }
                }
            },
        )
        TextEditRow(
            label = stringResource(R.string.schedule_action_hide),
            current = "",
            placeholder = stringResource(R.string.schedule_time_placeholder),
            onSave = { input ->
                parseMinuteOfDay(input)?.let { minute ->
                    schedules = HideContactsSchedule.mutate { list ->
                        list + HideSchedule(
                            id = newHideScheduleId(),
                            action = HideScheduleAction.HIDE,
                            kind = HideScheduleKind.REPEATING,
                            minuteOfDay = minute,
                        )
                    }
                }
            },
        )
        Text(
            stringResource(R.string.schedule_add_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

private fun scheduleTitle(schedule: HideSchedule): String = when (schedule.kind) {
    HideScheduleKind.REPEATING ->
        "%1$02d:%2$02d".format(schedule.minuteOfDay / 60, schedule.minuteOfDay % 60)
            .let { "每天 $it" }
    HideScheduleKind.ONCE ->
        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(schedule.atEpochMillis))
            .let { "一次 $it" }
}

/** "HH:mm" -> minuteOfDay, or null when the input is not a valid time of day. */
private fun parseMinuteOfDay(input: String): Int? {
    val match = Regex("""^(\d{1,2}):(\d{2})$""").find(input.trim()) ?: return null
    val hour = match.groupValues[1].toInt()
    val minute = match.groupValues[2].toInt()
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour * 60 + minute
}

@Composable
private fun NumberRow(label: String, key: String, default: Int) {
    TextEditRow(
        label = label,
        current = Prefs.getInt(key, default).toString(),
        numeric = true,
        onSave = { input -> input.toIntOrNull()?.let { Prefs.putInt(key, it) } },
    )
}

@Composable
private fun StringRow(label: String, key: String, default: String, placeholder: String) {
    TextEditRow(
        label = label,
        current = Prefs.getString(key, default),
        placeholder = placeholder,
        onSave = { Prefs.putString(key, it) },
    )
}
