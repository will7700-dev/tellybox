package com.tellybox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tellybox.app.App
import com.tellybox.app.data.Channel
import com.tellybox.app.data.Programme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LiveBrowseScreen(ui: UiState, onPlay: (String, Int) -> Unit) {
    val repo = App.repo
    val scope = rememberCoroutineScope()
    val groups by repo.groups.collectAsState()
    val channels by repo.channels.collectAsState()
    val epgVersion by repo.epgVersion.collectAsState()
    val lock by repo.lock.collectAsState()
    val now = rememberNow()
    var pinFor by remember { mutableStateOf<String?>(null) }

    val visibleGroups = remember(groups, channels, lock) { repo.visibleGroups(groups, channels, lock) }
    val counts = remember(channels) { channels.filter { !it.hidden }.groupingBy { it.groupId }.eachCount() }
    val groupId = ui.liveGroup?.takeIf { id -> visibleGroups.any { it.id == id && !it.locked } } ?: visibleGroups.firstOrNull()?.id
    val list = remember(groupId, channels, groups, lock) { repo.channelsIn(groupId, channels, groups, lock = lock) }

    if (channels.isEmpty()) {
        EmptyMessage("No channels yet. Loading the playlist, or open Settings and refresh it.")
        return
    }

    val returnIndex = list.indexOfFirst { it.streamId == ui.lastChannel }
    val listState = rememberLazyListState((returnIndex - 3).coerceAtLeast(0))
    val returnFocus = remember { FocusRequester() }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyColumn(Modifier.width(220.dp).fillMaxHeight()) {
            items(visibleGroups, key = { it.id }) { g ->
                val count = when (g.id) {
                    com.tellybox.app.data.GroupIds.ALL -> null
                    com.tellybox.app.data.GroupIds.FAVORITES -> channels.count { it.favorite && !it.hidden }
                    else -> counts[g.id]
                }
                TvItem(g.name, selected = g.id == groupId, trailing = if (g.locked) "🔒" else count?.toString()) {
                    if (g.locked) pinFor = g.id else ui.liveGroup = g.id
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = listState) {
            itemsIndexed(list, key = { _, c -> c.streamId }) { i, ch ->
                ChannelRow(
                    ch, now, epgVersion,
                    modifier = Modifier
                        .then(if (i == returnIndex) Modifier.focusRequester(returnFocus) else Modifier),
                    onLongClick = { scope.launch { repo.editChannel(ch.streamId) { e -> e.copy(favorite = !e.favorite) } } },
                ) { onPlay(groupId ?: com.tellybox.app.data.GroupIds.ALL, ch.streamId) }
            }
        }
    }
    pinFor?.let { id -> PinPrompt(onDismiss = { pinFor = null }) { ui.liveGroup = id; pinFor = null } }
    LaunchedEffect(Unit) {
        if (returnIndex >= 0) {
            delay(80)
            runCatching { returnFocus.requestFocus() }
            ui.lastChannel = null
        }
    }
}

@Composable
fun ChannelRow(
    ch: Channel,
    now: Long,
    epgVersion: Int,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val time = rememberTimeFormat()
    val minute = now / 60_000
    val nowNext by produceState<Pair<Programme?, Programme?>>(null to null, ch.epgId, ch.epgShiftMin, epgVersion, minute) {
        value = App.repo.nowNext(ch, System.currentTimeMillis())
    }
    FocusCard(onClick = onClick, onLongClick = onLongClick, selected = selected,
        modifier = modifier.fillMaxWidth().height(68.dp).padding(vertical = 2.dp)) {
        Row(Modifier.padding(horizontal = 12.dp).fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Text(ch.num.toString(), color = Dim, modifier = Modifier.width(44.dp), maxLines = 1)
            Logo(ch.logo, Modifier.size(width = 64.dp, height = 40.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ch.name, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (ch.favorite) Text("  ★", color = Accent)
                }
                val cur = nowNext.first
                if (cur != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${time(cur.start)}  ${cur.title}", style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        nowNext.second?.let { n ->
                            Text("  Next: ${time(n.start)} ${n.title}", style = MaterialTheme.typography.bodySmall, color = Dim,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    ProgressLine(cur.progress(now), Modifier.width(160.dp))
                } else {
                    Text(if (ch.favorite) "No programme information" else "No programme information  ·  hold OK for ★", style = MaterialTheme.typography.bodySmall, color = Dim, maxLines = 1)
                }
            }
        }
    }
}
