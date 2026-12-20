package com.tellybox.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.tellybox.app.App
import com.tellybox.app.data.Channel
import com.tellybox.app.data.Programme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val SLOT = 30 * 60_000L
private const val SLOTS = 4
private const val WINDOW = SLOT * SLOTS
private val LABEL_WIDTH = 190.dp
private val ROW_HEIGHT = 60.dp

private data class Cell(val start: Long, val stop: Long, val prog: Programme?) {
    val key: Long get() = prog?.start ?: -start
    operator fun contains(t: Long) = t in start until stop
}

private fun buildCells(progs: List<Programme>, from: Long, to: Long): List<Cell> {
    val out = ArrayList<Cell>()
    var t = from
    for (p in progs.sortedBy { it.start }) {
        if (p.stop <= t || p.start >= to) continue
        var s = maxOf(p.start, t)
        if (s - t < 120_000 && out.isNotEmpty()) s = t // swallow tiny gaps
        if (s > t) out += Cell(t, s, null)
        val e = minOf(p.stop, to)
        if (e > s) { out += Cell(s, e, p); t = e }
    }
    if (t < to) out += Cell(t, to, null)
    return out
}

private fun floorSlot(t: Long) = t - (t % SLOT)

@Composable
fun GuideScreen(ui: UiState, onPlay: (String, Int) -> Unit, onPlayVod: (List<VodItem>, Int, Long) -> Unit) {
    val repo = App.repo
    val groups by repo.groups.collectAsState()
    val channels by repo.channels.collectAsState()
    val epgVersion by repo.epgVersion.collectAsState()
    val lock by repo.lock.collectAsState()
    val recordings by repo.recordings.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val now = rememberNow()
    val time = rememberTimeFormat()
    var actionsFor by remember { mutableStateOf<Pair<Channel, Programme>?>(null) }
    var pinFor by remember { mutableStateOf<String?>(null) }
    val scheduled = remember(recordings) {
        recordings.filter { it.status == com.tellybox.app.data.RecStatus.SCHEDULED || it.status == com.tellybox.app.data.RecStatus.RECORDING }
            .associateBy { it.streamId to it.start }
    }

    val visibleGroups = remember(groups, channels, lock) { repo.visibleGroups(groups, channels, lock) }
    val groupId = ui.guideGroup?.takeIf { id -> visibleGroups.any { it.id == id && !it.locked } } ?: visibleGroups.firstOrNull()?.id
    val groupName = visibleGroups.firstOrNull { it.id == groupId }?.name ?: ""
    val list = remember(groupId, channels, groups, lock) { repo.channelsIn(groupId, channels, groups, lock = lock) }

    fun openCell(ch: Channel, cell: Cell) {
        val p = cell.prog
        val n = System.currentTimeMillis()
        when {
            p == null || p.isLive(n) -> onPlay(groupId ?: com.tellybox.app.data.GroupIds.ALL, ch.streamId)
            p.stop <= n && repo.canCatchUp(ch, p, n) ->
                onPlayVod(listOf(VodItem("${ch.name}: ${p.title}", repo.catchupUrl(ch, p), null)), 0, 0)
            else -> actionsFor = ch to p
        }
    }

    val minStart = floorSlot(now)
    var windowStart by remember { mutableLongStateOf(floorSlot(System.currentTimeMillis())) }
    var focusTarget by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var focused by remember { mutableStateOf<Pair<Channel, Cell>?>(null) }
    var pickGroup by remember { mutableStateOf(false) }
    val dayFormat = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }

    if (channels.isEmpty()) {
        EmptyMessage("No channels yet.")
        return
    }

    Column(Modifier.fillMaxSize()) {
        // Details of the focused programme
        Column(Modifier.fillMaxWidth().height(118.dp).padding(horizontal = 8.dp)) {
            val f = focused
            if (f == null) {
                Text("TV Guide  ·  ${dayFormat.format(Date(windowStart))}", style = MaterialTheme.typography.headlineSmall)
                Text("OK on a programme: watch, catch-up or record. Hold OK for more. Go past the right edge for later times.", color = Dim)
            } else {
                val (ch, cell) = f
                Text("${ch.num}  ${ch.name}", color = Accent, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                val p = cell.prog
                if (p != null) {
                    Text(p.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${dayFormat.format(Date(p.start))}  ${time(p.start)} – ${time(p.stop)}", color = Dim,
                        style = MaterialTheme.typography.bodySmall)
                    p.description?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text("No information", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
        // Time header
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(LABEL_WIDTH).padding(end = 6.dp)) {
                FocusCard(onClick = { pickGroup = true }, selected = true, modifier = Modifier.fillMaxWidth()) {
                    Text(groupName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                }
            }
            Row(Modifier.weight(1f)) {
                for (i in 0 until SLOTS) {
                    val t = windowStart + i * SLOT
                    Text(
                        time(t),
                        color = Dim, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f).padding(start = 6.dp), maxLines = 1,
                    )
                }
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(list, key = { _, c -> c.streamId }) { idx, ch ->
                GuideRow(
                    ch = ch,
                    windowStart = windowStart,
                    now = now,
                    epgVersion = epgVersion,
                    focusAt = focusTarget?.takeIf { it.first == idx }?.second,
                    onFocusConsumed = { focusTarget = null },
                    onFocusCell = { cell -> focused = ch to cell },
                    onShift = { dir, cell ->
                        if (dir > 0) {
                            val ns = windowStart + SLOT
                            windowStart = ns
                            val target = (cell.prog?.stop ?: cell.stop).coerceIn(ns, ns + WINDOW - 1)
                            focusTarget = idx to target
                            true
                        } else if (windowStart - SLOT >= minStart) {
                            val ns = windowStart - SLOT
                            windowStart = ns
                            val target = ((cell.prog?.start ?: cell.start) - 1).coerceIn(ns, ns + WINDOW - 1)
                            focusTarget = idx to target
                            true
                        } else false
                    },
                    scheduledStarts = scheduled.keys.filter { it.first == ch.streamId }.map { it.second }.toSet(),
                    onClick = { cell -> openCell(ch, cell) },
                    onLongClick = { cell -> cell.prog?.let { actionsFor = ch to it } },
                )
            }
        }
    }

    if (pickGroup) {
        PickerDialog("Choose group", visibleGroups, { it.name + if (it.locked) "  🔒" else "" }, onDismiss = { pickGroup = false },
            selected = { it.id == groupId }) {
            if (it.locked) pinFor = it.id else ui.guideGroup = it.id
            pickGroup = false
        }
    }
    pinFor?.let { id -> PinPrompt(onDismiss = { pinFor = null }) { ui.guideGroup = id; pinFor = null } }

    actionsFor?.let { (ch, p) ->
        val n = System.currentTimeMillis()
        val rec = scheduled[ch.streamId to p.start]
        val actions = buildList<Pair<String, () -> Unit>> {
            if (p.isLive(n)) add("Watch live" to { actionsFor = null; onPlay(groupId ?: com.tellybox.app.data.GroupIds.ALL, ch.streamId) })
            if (p.start < n && repo.canCatchUp(ch, p, n)) add("Watch from the start (catch-up)" to {
                actionsFor = null
                onPlayVod(listOf(VodItem("${ch.name}: ${p.title}", repo.catchupUrl(ch, p), null)), 0, 0)
            })
            if (p.stop > n) {
                if (rec != null) add("Cancel recording" to { actionsFor = null; scope.launch { repo.stopRecording(rec.id) } })
                else add("Record" to {
                    actionsFor = null
                    scope.launch { repo.scheduleRecording(ch, p.title, maxOf(p.start, n), p.stop) }
                })
            }
            if (isEmpty()) add("Catch-up is not available for this channel" to { actionsFor = null })
        }
        ActionDialog(p.title, "${ch.name}  ·  ${dayFormat.format(Date(p.start))}  ${time(p.start)} – ${time(p.stop)}" +
            (p.description?.let { "\n$it" } ?: ""), actions) { actionsFor = null }
    }
}

@Composable
private fun GuideRow(
    ch: Channel,
    windowStart: Long,
    now: Long,
    epgVersion: Int,
    focusAt: Long?,
    onFocusConsumed: () -> Unit,
    onFocusCell: (Cell) -> Unit,
    onShift: (Int, Cell) -> Boolean,
    scheduledStarts: Set<Long>,
    onClick: (Cell) -> Unit,
    onLongClick: (Cell) -> Unit,
) {
    val data by produceState<Pair<Long, List<Programme>>?>(null, ch.epgId, ch.epgShiftMin, windowStart, epgVersion) {
        value = windowStart to App.repo.programmes(ch, windowStart, windowStart + WINDOW)
    }
    val progs = data?.second ?: emptyList()
    val loaded = data?.first == windowStart
    val cells = remember(progs, windowStart) { buildCells(progs, windowStart, windowStart + WINDOW) }

    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT).padding(vertical = 2.dp)) {
        Row(Modifier.width(LABEL_WIDTH).fillMaxHeight().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(ch.num.toString(), color = Dim, modifier = Modifier.width(44.dp), maxLines = 1,
                style = MaterialTheme.typography.bodySmall)
            Logo(ch.logo, Modifier.size(width = 44.dp, height = 30.dp))
            Spacer(Modifier.width(8.dp))
            Text(ch.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.weight(1f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            cells.forEachIndexed { i, cell ->
                key(cell.key) {
                    val fr = remember { FocusRequester() }
                    val first = i == 0
                    val last = i == cells.lastIndex
                    val live = cell.prog?.isLive(now) == true
                    Surface(
                        onClick = { onClick(cell) },
                        onLongClick = { onLongClick(cell) },
                        modifier = Modifier
                            .weight((cell.stop - cell.start).toFloat())
                            .fillMaxHeight()
                            .padding(horizontal = 1.dp)
                            .focusRequester(fr)
                            .onFocusChanged { if (it.isFocused) onFocusCell(cell) }
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) false
                                else if (e.key == Key.DirectionRight && last) onShift(1, cell)
                                else if (e.key == Key.DirectionLeft && first) onShift(-1, cell)
                                else false
                            },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(4.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (live) Color(0xFF1E2A38) else PanelHigh.copy(alpha = 0.6f),
                            contentColor = Color.White,
                            focusedContainerColor = Accent,
                            focusedContentColor = Color.Black,
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                        border = ClickableSurfaceDefaults.border(
                            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(4.dp)),
                        ),
                    ) {
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                            val marker = if (cell.prog != null && cell.prog.start in scheduledStarts) "● " else ""
                            Text(marker + (cell.prog?.title ?: "No information"), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium)
                            if (live) {
                                Spacer(Modifier.height(6.dp))
                                ProgressLine(cell.prog!!.progress(now))
                            }
                        }
                    }
                    if (loaded && focusAt != null && focusAt in cell) {
                        LaunchedEffect(focusAt) {
                            runCatching { fr.requestFocus() }
                            onFocusConsumed()
                        }
                    }
                }
            }
        }
    }
}
