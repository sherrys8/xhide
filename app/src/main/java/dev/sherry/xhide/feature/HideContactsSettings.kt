package dev.sherry.xhide.feature

import android.app.Activity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import dev.sherry.xhide.ui.ContactPickerScreen
import dev.sherry.xhide.ui.Section
import dev.sherry.xhide.ui.SwitchRow
import dev.sherry.xhide.ui.TextEditRow
import dev.sherry.xhide.ui.ValueRow
import dev.sherry.xhide.core.Prefs
import dev.sherry.xhide.ui.DiagnosticsBlock
import dev.sherry.xhide.ui.showComposeDialog

/**
 * The 密友 settings page, drawn inside WeChat's process.
 *
 * Rows that show a stored value keep it in local state and write through on change: a row reading a
 * preference delegate directly compiles but never repaints.
 */
fun showHideContactsSettings(activity: Activity) = showComposeDialog(activity) { HideContactsSettings() }

@Composable
fun HideContactsSettings() {
    var pickingList by remember { mutableStateOf(false) }

    if (pickingList) {
        ContactPickerScreen(onDone = { pickingList = false })
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge)

        Section(stringResource(R.string.settings_switches)) {
            SwitchRow(
                label = stringResource(R.string.settings_feature_switch),
                description = stringResource(R.string.settings_feature_switch_desc),
                initialChecked = HideContacts.isEnabled,
                onChange = { HideContacts.setEnabled(it) },
            )
            ValueRow(
                label = stringResource(R.string.settings_hide_list),
                value = stringResource(R.string.settings_hide_list_value, HideContacts.hiddenContacts.size),
                onClick = { pickingList = true },
            )
            StringRow(
                label = stringResource(R.string.setting_settings_command),
                key = "hide_settings_command",
                default = SettingsEntryPoint.DEFAULT_SETTINGS_COMMAND,
                placeholder = SettingsEntryPoint.DEFAULT_SETTINGS_COMMAND,
            )
            Text(
                stringResource(R.string.settings_entry_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }

        Section(stringResource(R.string.settings_timing)) {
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

        // Surface switches appear per group as each surface is implemented, so no control here can
        // ever be decoration.
        Section(stringResource(R.string.settings_surfaces)) {
            Text(
                stringResource(R.string.settings_surfaces_pending),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }

        DiagnosticsBlock()
    }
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
