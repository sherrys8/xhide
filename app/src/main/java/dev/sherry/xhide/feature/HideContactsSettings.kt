package dev.sherry.xhide.feature

import android.app.Activity
import android.content.Intent
import android.os.Process
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sherry.xhide.BuildConfig
import dev.sherry.xhide.R
import dev.sherry.xhide.boot.SettingsEntryPoint
import dev.sherry.xhide.core.Boot
import dev.sherry.xhide.core.DexResolve
import dev.sherry.xhide.core.DexStatus
import dev.sherry.xhide.core.IconRestoreReceiver
import dev.sherry.xhide.core.LogExport
import dev.sherry.xhide.core.Prefs
import dev.sherry.xhide.core.background
import dev.sherry.xhide.core.mainPost
import dev.sherry.xhide.core.showToast
import dev.sherry.xhide.core.showToast
import dev.sherry.xhide.ui.Appearance
import dev.sherry.xhide.ui.ContactPickerScreen
import dev.sherry.xhide.ui.KvRow
import dev.sherry.xhide.ui.RowDivider
import dev.sherry.xhide.ui.SheetBand
import dev.sherry.xhide.ui.SheetCard
import dev.sherry.xhide.ui.SheetChipsRow
import dev.sherry.xhide.ui.SheetFoot
import dev.sherry.xhide.ui.SheetPane
import dev.sherry.xhide.ui.SheetScaffold
import dev.sherry.xhide.ui.SheetSection
import dev.sherry.xhide.ui.SheetSwitchRow
import dev.sherry.xhide.ui.SheetValueRow
import dev.sherry.xhide.ui.TextEditRow
import dev.sherry.xhide.ui.diagnosticsRows
import dev.sherry.xhide.ui.showComposeDialog
import dev.sherry.xhide.ui.showComposeSheet

/**
 * V8 settings drawer, drawn inside WeChat's process: a 72% bottom sheet with a master status band
 * above three tabs (状态 / 隐藏面 / 更多). Surfaces drill in per group; secondary values, commands,
 * schedules and diagnostics live in 更多. Rows keep their value in local state and write through on
 * change — a row reading a preference delegate directly compiles but never repaints.
 */
fun showHideContactsSettings(activity: Activity) = showComposeSheet(activity) { dismiss ->
    HideContactsSettings(onClose = dismiss)
}

private enum class SettingsTab(val labelRes: Int) {
    STATE(R.string.tab_state),
    SURFACES(R.string.tab_surfaces),
    MORE(R.string.tab_more),
}

@Composable
fun HideContactsSettings(onClose: () -> Unit) {
    var pickingList by remember { mutableStateOf(false) }
    var groupView by remember { mutableStateOf<SurfaceGroup?>(null) }

    if (pickingList) {
        ContactPickerScreen(onDone = { pickingList = false })
        return
    }

    val tabs = SettingsTab.entries.map { stringResource(it.labelRes) }
    val drilled = groupView

    SheetScaffold(
        title = drilled?.let { stringResource(it.titleRes) } ?: stringResource(R.string.settings_title),
        tabs = if (drilled == null) tabs else null,
        onClose = onClose,
        onBack = if (drilled != null) {{ groupView = null }} else null,
        band = if (drilled == null) {{ StatusBand() }} else null,
    ) { tab ->
        if (drilled != null) {
            GroupPane(drilled)
        } else {
            when (SettingsTab.entries[tab]) {
                SettingsTab.STATE -> StatePane(onPickList = { pickingList = true })
                SettingsTab.SURFACES -> SurfacesPane(onDrill = { groupView = it })
                SettingsTab.MORE -> MorePane()
            }
        }
    }
}

/** The band stays above the tabs on every page, so the current state is always one glance away. */
@Composable
private fun StatusBand() {
    var master by remember { mutableStateOf(HideContacts.isEnabled) }
    val friends = HideContacts.hiddenContacts.size
    val surfaces = HideSurface.entries.count { surfaceOn(it) }
    val env = when {
        HideContacts.hideOnLeave -> stringResource(R.string.band_env_leave)
        HideContacts.hideOnLock -> stringResource(R.string.band_env_lock)
        else -> stringResource(R.string.band_env_manual)
    }
    val word = when {
        !master -> stringResource(R.string.band_word_off)
        HideContacts.isHidingActive -> stringResource(R.string.band_word_hiding)
        else -> stringResource(R.string.band_word_shown)
    }
    val meta = if (!master) {
        stringResource(R.string.band_meta_off)
    } else {
        stringResource(R.string.band_meta_format, friends, surfaces, env)
    }
    SheetBand(word, meta, master) { next ->
        master = next
        HideContacts.setEnabled(next)
    }
}

@Composable
private fun StatePane(onPickList: () -> Unit) {
    var settingsEntry by remember { mutableStateOf(Prefs.getBool("hide_settings_page_entry", true)) }
    var leave by remember { mutableStateOf(HideContacts.hideOnLeave) }
    var lock by remember { mutableStateOf(HideContacts.hideOnLock) }
    var longPress by remember { mutableStateOf(HideContacts.gestureLongPressEnabled) }
    var tripleTap by remember { mutableStateOf(HideContacts.gestureTripleTapEnabled) }
    var glass by remember { mutableStateOf(Appearance.liquidGlass) }
    var monet by remember { mutableStateOf(Appearance.monetColor) }

    SheetPane {
        SheetSection(stringResource(R.string.section_list_entry))
        SheetCard {
            SheetValueRow(
                label = stringResource(R.string.row_hide_list),
                description = stringResource(R.string.row_hide_list_desc),
                value = stringResource(R.string.list_count, HideContacts.hiddenContacts.size),
                onClick = onPickList,
            )
            RowDivider()
            SheetSwitchRow(
                label = stringResource(R.string.setting_settings_page_switch),
                description = stringResource(R.string.setting_settings_page_switch_desc),
                initialChecked = settingsEntry,
                onChange = {
                    settingsEntry = it
                    Prefs.putBool("hide_settings_page_entry", it)
                },
            )
            RowDivider()
            IconRestoreRow()
        }

        SheetSection(stringResource(R.string.tab_timing))
        SheetCard {
            SheetSwitchRow(
                label = stringResource(R.string.setting_hide_on_leave),
                description = stringResource(R.string.setting_hide_on_leave_desc),
                initialChecked = leave,
                onChange = {
                    leave = it
                    HideContacts.hideOnLeave = it
                },
            )
            RowDivider()
            SheetSwitchRow(
                label = stringResource(R.string.setting_hide_on_lock),
                description = stringResource(R.string.setting_hide_on_lock_desc),
                initialChecked = lock,
                onChange = {
                    lock = it
                    HideContacts.hideOnLock = it
                },
            )
            RowDivider()
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(stringResource(R.string.recover_label), fontSize = 15.sp)
                Text(
                    stringResource(R.string.recover_desc),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                )
                SheetChipsRow(
                    listOf(
                        stringResource(R.string.chip_long) to longPress,
                        stringResource(R.string.chip_triple) to tripleTap,
                    ),
                ) { index ->
                    if (index == 0) {
                        longPress = !longPress
                        HideContacts.gestureLongPressEnabled = longPress
                    } else {
                        tripleTap = !tripleTap
                        HideContacts.gestureTripleTapEnabled = tripleTap
                    }
                }
            }
        }

        SheetSection(stringResource(R.string.appearance_short), note = stringResource(R.string.note_sheet_only))
        SheetCard {
            SheetSwitchRow(
                label = stringResource(R.string.setting_liquid_glass),
                description = stringResource(R.string.setting_liquid_glass_desc),
                initialChecked = glass,
                onChange = {
                    glass = it
                    Appearance.setGlassEnabled(it)
                },
            )
            RowDivider()
            SheetSwitchRow(
                label = stringResource(R.string.setting_monet_color),
                description = stringResource(R.string.setting_monet_color_desc),
                initialChecked = monet,
                onChange = {
                    monet = it
                    Appearance.setMonetEnabled(it)
                },
            )
        }
        SheetFoot(stringResource(R.string.foot_more_hint))
    }
}

/** Six drill-in rows with live counts; the long flat switch list lives one level down. */
@Composable
private fun SurfacesPane(onDrill: (SurfaceGroup) -> Unit) {
    var revision by remember { mutableStateOf(0) }
    val totalOn = remember(revision) { HideSurface.entries.count { surfaceOn(it) } }

    SheetPane {
        SheetSection(stringResource(R.string.surfaces_on_format, totalOn))
        SheetCard {
            SurfaceGroup.entries.forEachIndexed { index, group ->
                if (index > 0) RowDivider()
                val surfaces = HideSurface.entries.filter { it.group == group }
                val onSurfaces = remember(revision, group) { surfaces.filter { surfaceOn(it) } }
                val onNames = onSurfaces.map { stringResource(it.labelRes) }
                val extra = if (group == SurfaceGroup.CALL) 1 else 0
                val onCount = onNames.size +
                    (if (group == SurfaceGroup.CALL && HideContacts.autoRejectVoip) 1 else 0)
                SheetValueRow(
                    label = stringResource(group.titleRes),
                    description = onNames.joinToString(" · ").ifEmpty { stringResource(R.string.surfaces_all_off) },
                    value = "$onCount/${surfaces.size + extra}",
                    onClick = { onDrill(group) },
                )
            }
        }
        SheetFoot(stringResource(R.string.surfaces_drill_hint))
    }
}

@Composable
private fun GroupPane(group: SurfaceGroup) {
    var revision by remember { mutableStateOf(0) }
    val surfaces = HideSurface.entries.filter { it.group == group }
    val hasAutoReject = group == SurfaceGroup.CALL
    val total = surfaces.size + (if (hasAutoReject) 1 else 0)
    val onCount = remember(revision) {
        surfaces.count { surfaceOn(it) } + (if (hasAutoReject && HideContacts.autoRejectVoip) 1 else 0)
    }

    SheetPane {
        SheetSection(stringResource(R.string.group_on_format, onCount, total))
        SheetCard {
            surfaces.forEachIndexed { index, surface ->
                if (index > 0) RowDivider()
                SheetSwitchRow(
                    label = stringResource(surface.labelRes),
                    description = stringResource(surface.descriptionRes),
                    initialChecked = surfaceOn(surface),
                    onChange = {
                        setSurfaceOn(surface, it)
                        revision++
                    },
                )
                if (surface == HideSurface.VOIP) {
                    RowDivider()
                    SheetSwitchRow(
                        label = stringResource(R.string.setting_voip_auto_reject),
                        description = stringResource(R.string.setting_voip_auto_reject_desc),
                        initialChecked = HideContacts.autoRejectVoip,
                        onChange = {
                            HideContacts.autoRejectVoip = it
                            revision++
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MorePane() {
    SheetPane {
        SheetSection(stringResource(R.string.section_cmds))
        SheetCard {
            StringRow(
                label = stringResource(R.string.setting_settings_command),
                key = "hide_settings_command",
                default = SettingsEntryPoint.DEFAULT_SETTINGS_COMMAND,
                placeholder = SettingsEntryPoint.DEFAULT_SETTINGS_COMMAND,
            )
            RowDivider()
            StringRow(
                label = stringResource(R.string.setting_show_command),
                key = "hide_show_command",
                default = HideContacts.DEFAULT_SHOW_COMMAND,
                placeholder = HideContacts.DEFAULT_SHOW_COMMAND,
            )
            RowDivider()
            StringRow(
                label = stringResource(R.string.setting_hide_command),
                key = "hide_hide_command",
                default = HideContacts.DEFAULT_HIDE_COMMAND,
                placeholder = HideContacts.DEFAULT_HIDE_COMMAND,
            )
        }
        SheetFoot(stringResource(R.string.settings_entry_hint))

        SheetSection(stringResource(R.string.section_params))
        SheetCard {
            NumberRow(stringResource(R.string.setting_hide_away_settle), "hide_away_settle_ms", 350)
            RowDivider()
            NumberRow(stringResource(R.string.setting_long_press_ms), "hide_long_press_ms", 500)
            RowDivider()
            NumberRow(stringResource(R.string.setting_triple_tap_ms), "hide_triple_tap_ms", 500)
        }

        SheetSection(stringResource(R.string.section_hints))
        SheetCard {
            StringRow(
                label = stringResource(R.string.setting_show_hint),
                key = "hide_show_hint_text",
                default = "",
                placeholder = stringResource(R.string.setting_hint_placeholder),
            )
            RowDivider()
            StringRow(
                label = stringResource(R.string.setting_hide_hint),
                key = "hide_hide_hint_text",
                default = "",
                placeholder = stringResource(R.string.setting_hint_placeholder),
            )
        }

        ScheduleCard()
        DiagnosticsCard()
        SheetFoot(BuildConfig.VERSION_NAME)
    }
}

@Composable
private fun ScheduleCard() {
    var schedules by remember { mutableStateOf(HideContactsSchedule.schedules) }
    var adding by remember { mutableStateOf(false) }
    var draftTime by remember { mutableStateOf("") }
    var draftAction by remember { mutableStateOf(HideScheduleAction.HIDE) }

    SheetSection(stringResource(R.string.tab_schedule), note = stringResource(R.string.sched_note))
    SheetCard {
        if (schedules.isEmpty() && !adding) {
            Text(
                stringResource(R.string.schedule_none),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }

        schedules.forEachIndexed { index, schedule ->
            if (index > 0) RowDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(scheduleTitle(schedule), fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text(
                    stringResource(
                        if (schedule.action == HideScheduleAction.SHOW) R.string.schedule_action_show
                        else R.string.schedule_action_hide
                    ),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.schedule_delete),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable {
                            schedules = HideContactsSchedule.mutate { list -> list.filterNot { it.id == schedule.id } }
                        }
                        .padding(start = 12.dp),
                )
            }
        }

        if (adding) {
            RowDivider()
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = draftTime,
                    onValueChange = { draftTime = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.schedule_time_placeholder)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                SheetChipsRow(
                    listOf(
                        stringResource(R.string.schedule_action_show) to (draftAction == HideScheduleAction.SHOW),
                        stringResource(R.string.schedule_action_hide) to (draftAction == HideScheduleAction.HIDE),
                    ),
                ) { index ->
                    draftAction = if (index == 0) HideScheduleAction.SHOW else HideScheduleAction.HIDE
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                ) {
                    TextButton(onClick = { adding = false }) { Text("取消") }
                    Button(onClick = {
                        parseMinuteOfDay(draftTime)?.let { minute ->
                            schedules = HideContactsSchedule.mutate { list ->
                                list + HideSchedule(
                                    id = newHideScheduleId(),
                                    action = draftAction,
                                    kind = HideScheduleKind.REPEATING,
                                    minuteOfDay = minute,
                                )
                            }
                            adding = false
                            draftTime = ""
                        }
                    }) { Text("确定") }
                }
            }
        } else {
            RowDivider()
            SheetValueRow(
                label = stringResource(R.string.sched_add_row),
                value = "+",
                onClick = { adding = true },
                chevron = false,
            )
        }
    }
}

@Composable
private fun DiagnosticsCard() {
    var open by remember { mutableStateOf(false) }
    var resolveOpen by remember { mutableStateOf(false) }
    val rows = diagnosticsRows()
    val issues = Boot.diagnostics()
    val report = remember { Boot.resolutionReport() }
    val ok = report.count { it.status == DexStatus.SUCCESS }
    val bad = report.count { it.status == DexStatus.UNEXPECTED_FAILURE }
    val expected = report.count { it.status == DexStatus.EXPECTED_FAILURE }
    val context = LocalContext.current

    SheetSection(stringResource(R.string.diag_title))
    SheetCard {
        SheetValueRow(
            label = stringResource(R.string.row_run_info),
            description = stringResource(R.string.row_run_info_desc),
            value = stringResource(R.string.diag_items_format, rows.size),
            onClick = { open = !open },
        )
        if (open) {
            RowDivider()
            rows.forEach { (label, value) -> KvRow(label, value) }
        }
        RowDivider()
        SheetValueRow(
            label = stringResource(R.string.diag_resolve),
            value = stringResource(R.string.diag_resolve_format, ok, bad, expected),
            onClick = { resolveOpen = !resolveOpen },
        )
        if (resolveOpen) {
            RowDivider()
            report.forEach { entry ->
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(
                        entry.key,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(
                            when (entry.status) {
                                DexStatus.SUCCESS -> R.string.diag_status_ok
                                DexStatus.UNEXPECTED_FAILURE -> R.string.diag_status_bad
                                DexStatus.EXPECTED_FAILURE -> R.string.diag_status_expected
                                DexStatus.PENDING -> R.string.diag_status_pending
                            }
                        ),
                        fontSize = 11.sp,
                        color = if (entry.status == DexStatus.UNEXPECTED_FAILURE) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
        RowDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.clear_resolve_row), fontSize = 15.sp)
                Text(
                    stringResource(R.string.clear_resolve_desc),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            Text(
                stringResource(R.string.clear_resolve_action),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .clickable { showClearResolveConfirm(context) }
                    .padding(start = 12.dp),
            )
        }
        if (issues.isNotEmpty()) {
            RowDivider()
            issues.forEach { issue ->
                Text(
                    issue,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            Button(
                onClick = {
                    background {
                        val message = LogExport.exportNow(context)
                        mainPost { showToast(context, message) }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(stringResource(R.string.main_export_btn))
            }
        }
    }
}

private fun showClearResolveConfirm(context: android.content.Context) {
    var dialog: androidx.activity.ComponentDialog? = null
    dialog = showComposeDialog(context) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.clear_confirm_title), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.clear_confirm_body),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { dialog?.dismiss() }, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(
                    onClick = {
                        DexResolve.clearCache()
                        Process.killProcess(Process.myPid())
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("确定") }
            }
        }
    }
}

/**
 * The only recovery path when the desktop icon is hidden and the app has no visible entry: this
 * sheet runs in WeChat, which cannot flip the module's component itself, so it fires an explicit
 * broadcast the module app answers with 重新显示.
 */
@Composable
private fun IconRestoreRow() {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.drawer_icon_label), fontSize = 15.sp)
            Text(
                stringResource(R.string.drawer_icon_desc),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Text(
            stringResource(R.string.drawer_icon_action),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clickable {
                    // The hidden app sits in the stopped state (no launcher entry to wake it), and
                    // stopped packages silently drop broadcasts without this flag — adb proved the
                    // receiver never ran without it.
                    context.sendBroadcast(
                        Intent(IconRestoreReceiver.ACTION)
                            .setComponent(
                                android.content.ComponentName(
                                    BuildConfig.APPLICATION_ID,
                                    IconRestoreReceiver::class.java.name,
                                ),
                            )
                            .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
                    )
                    showToast(context, context.getString(R.string.drawer_icon_sent))
                }
                .padding(start = 12.dp),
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