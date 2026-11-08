package dev.sherry.xhide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    var chatTimes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }

    fun load() {
        loading = true
        failure = null
        // The host database is only reachable once WeChat has opened it, so this is retried by hand
        // rather than blocking the dialog.
        background {
            val result = runCatching { Database.friends() }
            val times = Database.chatTimes()
            mainPost {
                contacts = result.getOrElse { error ->
                    Logger.e("ContactPicker", "friend query failed", error)
                    failure = error.message ?: error::class.java.simpleName
                    emptyList()
                }
                chatTimes = times
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { if (contacts.isEmpty()) load() }

    // The picker is drawn inside the 72% V8 drawer, so the list takes the remaining height and the
    // action row stays pinned at the bottom instead of being clipped.
    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
                    .clickable(onClick = onDone),
                contentAlignment = Alignment.Center,
            ) {
                Text("‹", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                "配置隐藏列表",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("搜索昵称、备注或 wxid") },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )

        // Selected rows pin to the top; inside each block the latest chat comes first. sortedWith
        // is stable, so contacts without a conversation row keep the database order at the bottom.
        val visible = remember(query, contacts, selected.value, chatTimes) {
            val needle = query.trim()
            val filtered = if (needle.isEmpty()) contacts else contacts.filter { contact ->
                contact.displayName.contains(needle, ignoreCase = true) ||
                    contact.wxId.contains(needle, ignoreCase = true)
            }
            filtered.sortedWith(
                compareByDescending<Database.Contact> { it.wxId in selected.value }
                    .thenByDescending { chatTimes[it.wxId] ?: 0L }
            )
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
