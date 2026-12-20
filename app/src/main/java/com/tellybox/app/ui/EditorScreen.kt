package com.tellybox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tellybox.app.App
import com.tellybox.app.data.Channel
import com.tellybox.app.data.EpgChannelEntity
import com.tellybox.app.data.Group
import com.tellybox.app.data.Programme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Playlist editor: rename / hide / reorder groups and channels, move channels between groups,
 * and fix the TV guide by linking a channel to any XMLTV channel and shifting its times.
 */
@Composable
fun EditorScreen(ui: UiState) {
    val repo = App.repo
    val scope = rememberCoroutineScope()
    val groups by repo.groups.collectAsState()
    val channels by repo.channels.collectAsState()
    val epgVersion by repo.epgVersion.collectAsState()
    val now = rememberNow()
    val time = rememberTimeFormat()

    val groupId = ui.editorGroup?.takeIf { id -> groups.any { it.id == id } } ?: groups.firstOrNull()?.id
    val group = groups.firstOrNull { it.id == groupId }
    val list = remember(groupId, channels, groups) { repo.channelsIn(groupId, channels, groups, includeHidden = true, lock = null) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var renameGroup by remember { mutableStateOf(false) }

    if (groups.isEmpty()) {
        EmptyMessage("No playlist loaded yet.")
        return
    }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.width(220.dp).fillMaxHeight()) {
            SectionTitle("Groups")
            LazyColumn {
                items(groups, key = { it.id }) { g ->
                    TvItem(
                        g.name,
                        selected = g.id == groupId,
                        dim = g.hidden,
                        supporting = when {
                            g.hidden -> "Hidden"
                            g.name != g.originalName -> "Renamed from ${g.originalName}"
                            else -> null
                        },
                    ) { ui.editorGroup = g.id }
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (group != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(group.name, style = MaterialTheme.typography.titleLarge, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TvButton("Rename") { renameGroup = true }
                    TvButton(if (group.hidden) "Show" else "Hide") {
                        scope.launch { repo.editGroup(group.id) { it.copy(hidden = !group.hidden) } }
                    }
                    TvButton("▲") { scope.launch { repo.moveGroup(group.id, -1) } }
                    TvButton("▼") { scope.launch { repo.moveGroup(group.id, 1) } }
                }
                Text("Select a channel to rename it, move it, hide it or fix its TV guide.",
                    color = Dim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
            }
            LazyColumn {
                items(list, key = { it.streamId }) { ch ->
                    val nowTitle by produceState<String?>(null, ch.epgId, ch.epgShiftMin, epgVersion, now / 60_000) {
                        value = repo.nowNext(ch, System.currentTimeMillis()).first?.let { "${time(it.start)} ${it.title}" }
                    }
                    val flags = listOfNotNull(
                        if (ch.hidden) "Hidden" else null,
                        if (ch.favorite) "★" else null,
                        if (ch.epgShiftMin != 0) "Shift ${formatShift(ch.epgShiftMin)}" else null,
                        if (ch.epgOverridden) "EPG edited" else null,
                    ).joinToString("  ")
                    TvItem(
                        "${ch.num}  ${ch.name}",
                        dim = ch.hidden,
                        supporting = "Guide: ${ch.epgId ?: "none"}" + (nowTitle?.let { "  ·  $it" } ?: "  ·  no data"),
                        trailing = flags.ifEmpty { null },
                    ) { editing = ch.streamId }
                }
            }
        }
    }

    if (renameGroup && group != null) {
        TextEntryDialog("Rename group", group.name, onDismiss = { renameGroup = false }) { name ->
            renameGroup = false
            scope.launch {
                repo.editGroup(group.id) { it.copy(customName = name.trim().takeIf { n -> n.isNotEmpty() && n != group.originalName }) }
            }
        }
    }
    editing?.let { id ->
        val ch = channels.firstOrNull { it.streamId == id }
        if (ch == null) editing = null else ChannelEditDialog(ch, groups, epgVersion) { editing = null }
    }
}

@Composable
private fun ChannelEditDialog(ch: Channel, groups: List<Group>, epgVersion: Int, onDismiss: () -> Unit) {
    val repo = App.repo
    val scope = rememberCoroutineScope()
    val time = rememberTimeFormat()
    var rename by remember { mutableStateOf(false) }
    var pickGroup by remember { mutableStateOf(false) }
    var pickEpg by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val preview by produceState<List<Programme>>(emptyList(), ch.epgId, ch.epgShiftMin, epgVersion) {
        val now = System.currentTimeMillis()
        value = repo.programmes(ch, now, now + 4 * 3_600_000L).take(3)
    }
    fun edit(change: (com.tellybox.app.data.ChannelEdit) -> com.tellybox.app.data.ChannelEdit) {
        scope.launch { repo.editChannel(ch.streamId, change) }
    }

    TvDialog(onDismiss, width = 820.dp) {
        Text("Edit channel", style = MaterialTheme.typography.titleLarge)
        Text("${ch.num}  ${ch.originalName}", color = Dim)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            TvItem("Name", supporting = ch.name, trailing = if (ch.name != ch.originalName) "edited" else null,
                modifier = Modifier.focusRequester(focus)) { rename = true }
            TvItem("Group", supporting = groups.firstOrNull { it.id == ch.groupId }?.name ?: ch.groupId) { pickGroup = true }

            Spacer(Modifier.height(8.dp))
            SectionTitle("TV guide (EPG)")
            TvItem(
                "Guide channel",
                supporting = (ch.epgId ?: "none") + if (ch.epgOverridden) "   (provider: ${ch.providerEpgId ?: "none"})" else "   (from provider)",
                trailing = "Change",
            ) { pickEpg = true }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 6.dp)) {
                Text("Time shift: ${formatShift(ch.epgShiftMin)}", modifier = Modifier.width(200.dp))
                TvButton("−1h") { edit { it.copy(epgShiftMin = it.epgShiftMin - 60) } }
                TvButton("−15m") { edit { it.copy(epgShiftMin = it.epgShiftMin - 15) } }
                TvButton("+15m") { edit { it.copy(epgShiftMin = it.epgShiftMin + 15) } }
                TvButton("+1h") { edit { it.copy(epgShiftMin = it.epgShiftMin + 60) } }
                TvButton("Reset") { edit { it.copy(epgShiftMin = 0) } }
            }
            if (preview.isEmpty()) {
                Text("No guide data for this channel right now.", color = Dim, style = MaterialTheme.typography.bodySmall)
            } else {
                preview.forEach { p ->
                    Text("${time(p.start)}–${time(p.stop)}  ${p.title}", style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Spacer(Modifier.height(8.dp))
            SectionTitle("Display")
            TvItem("Favourite", trailing = if (ch.favorite) "Yes" else "No") { edit { it.copy(favorite = !it.favorite) } }
            TvItem("Hidden", trailing = if (ch.hidden) "Yes" else "No") { edit { it.copy(hidden = !it.hidden) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                TvButton("Move up") { scope.launch { repo.moveChannel(ch.streamId, -1) } }
                TvButton("Move down") { scope.launch { repo.moveChannel(ch.streamId, 1) } }
                TvButton("Reset all edits") {
                    edit { com.tellybox.app.data.ChannelEdit(it.streamId, favorite = it.favorite, sortIndex = it.sortIndex) }
                }
                TvButton("Done", onClick = onDismiss)
            }
        }
        LaunchedEffect(Unit) { delay(60); runCatching { focus.requestFocus() } }
    }

    if (rename) {
        TextEntryDialog("Channel name", ch.name, onDismiss = { rename = false }) { name ->
            rename = false
            edit { it.copy(customName = name.trim().takeIf { n -> n.isNotEmpty() && n != ch.originalName }) }
        }
    }
    if (pickGroup) {
        PickerDialog("Move to group", groups, { it.name }, onDismiss = { pickGroup = false },
            selected = { it.id == ch.groupId }) { g ->
            pickGroup = false
            edit { it.copy(customCategoryId = g.id.takeIf { id -> id != ch.originalGroupId }, sortIndex = null) }
        }
    }
    if (pickEpg) {
        EpgPickerDialog(ch, onDismiss = { pickEpg = false }) { override ->
            pickEpg = false
            edit { it.copy(epgOverride = override) }
        }
    }
}

/** Search the loaded XMLTV channels and link one to this channel. */
@Composable
private fun EpgPickerDialog(ch: Channel, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    val repo = App.repo
    val time = rememberTimeFormat()
    var query by remember { mutableStateOf(ch.originalName.replace(Regex("^[A-Z]{2,3}\\s*[:|\\-]\\s*"), "").take(20)) }
    var searchOpen by remember { mutableStateOf(false) }
    val results by produceState<List<EpgChannelEntity>?>(null, query) { value = repo.searchEpgChannels(query) }
    val focus = remember { FocusRequester() }

    TvDialog(onDismiss, width = 860.dp) {
        Text("Link a guide channel to ${ch.name}", style = MaterialTheme.typography.titleLarge, maxLines = 1)
        Spacer(Modifier.height(8.dp))
        TvTextField("Search guide channels", query, { query = it }, Modifier.focusRequester(focus))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            TvButton("Use provider's guide (${ch.providerEpgId ?: "none"})") { onPick(null) }
            TvButton("No guide") { onPick("") }
        }
        val list = results
        when {
            list == null -> Text("Searching…", color = Dim)
            list.isEmpty() -> Text("No guide channels match. Is the TV guide loaded? (Settings → Refresh TV guide)", color = Dim)
            else -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(list, key = { it.id }) { e ->
                    val nowTitle by produceState<String?>(null, e.id) {
                        value = repo.nowNext(e.id, 0, System.currentTimeMillis()).first?.let { "${time(it.start)} ${it.title}" }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Logo(e.icon, Modifier.size(width = 48.dp, height = 32.dp))
                        Spacer(Modifier.width(8.dp))
                        TvItem(
                            e.name,
                            selected = e.id.equals(ch.epgId, ignoreCase = true),
                            supporting = "${e.id}  ·  ${nowTitle ?: "no programmes"}",
                            modifier = Modifier.fillMaxWidth(),
                        ) { onPick(e.id) }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { delay(60); runCatching { focus.requestFocus() } }
    }
}
