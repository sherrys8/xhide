package dev.sherry.xhide.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.background
import dev.sherry.xhide.core.mainPost
import dev.sherry.xhide.feature.HideContacts
import dev.sherry.xhide.host.Database

/**
 * The hidden list editor: WeChat's own friend list, multi-select, saved on 确定.
 *
 * Only individual contacts are offered — groups, official accounts and system accounts are excluded
 * by the query itself, so a group can never end up in a list whose surfaces all key off a talker
 * wxid.
 */
@Composable
fun ContactPickerScreen(onDone: () -> Unit) {
    var contacts by remember { mutableStateOf<List<Database.Contact>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateOf(HideContacts.hiddenContacts.toSet()) }

    fun load() {
        loading = true
        failure = null
        // The host database is only reachable once WeChat has opened it, so this is retried by hand
        // rather than blocking the dialog.
        background {
            val result = runCatching { Database.friends() }
            mainPost {
                contacts = result.getOrElse { error ->
                    Logger.e("ContactPicker", "friend query failed", error)
                    failure = error.message ?: error::class.java.simpleName
                    emptyList()
                }
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { if (contacts.isEmpty()) load() }

    // The picker is drawn inside the 62% V7 drawer, so the list takes the remaining height and the
    // action row stays pinned at the bottom instead of being clipped.
    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        Text("配置隐藏列表", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("搜索昵称、备注或 wxid") },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )

        val visible = remember(query, contacts) {
            val needle = query.trim()
            if (needle.isEmpty()) contacts else contacts.filter { contact ->
                contact.displayName.contains(needle, ignoreCase = true) ||
                    contact.wxId.contains(needle, ignoreCase = true)
            }
        }

        when {
            loading && contacts.isEmpty() -> Text("正在读取通讯录…")
            failure != null -> Text("读取失败：$failure", color = MaterialTheme.colorScheme.error)
            visible.isEmpty() -> Text("没有符合条件的联系人")
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            items(visible, key = { it.wxId }) { contact ->
                CheckableRow(
                    label = contact.displayName,
                    sublabel = contact.wxId,
                    checked = contact.wxId in selected.value,
                    onChange = { next ->
                        selected.value = if (next) selected.value + contact.wxId
                        else selected.value - contact.wxId
                    },
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            TextButton(onClick = { load() }, modifier = Modifier.weight(1f)) { Text("重新读取") }
            TextButton(onClick = onDone, modifier = Modifier.weight(1f)) { Text("取消") }
            Button(onClick = {
                HideContacts.hiddenContacts = selected.value
                onDone()
            }, modifier = Modifier.weight(1f)) { Text("保存") }
        }
    }
}
