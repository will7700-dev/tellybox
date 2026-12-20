package com.tellybox.app.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.tellybox.app.App
import com.tellybox.app.data.GroupIds
import kotlinx.coroutines.delay

/**
 * Up to four channels at once. The focused tile has sound; OK changes its channel, ☰ switches 2/4 tiles.
 * How many streams play smoothly depends on the device's video decoders and the account's connection limit.
 */
@Composable
fun MultiViewScreen(initial: List<Int>, onExit: () -> Unit) {
    val repo = App.repo
    val context = LocalContext.current
    val view = LocalView.current
    val channels by repo.channels.collectAsState()
    val groups by repo.groups.collectAsState()
    val lock by repo.lock.collectAsState()
    val all = remember(channels, groups, lock) { repo.channelsIn(GroupIds.ALL, channels, groups, lock = lock) }
    val ids = remember { mutableStateListOf<Int>().apply { addAll((initial + List(4) { -1 }).take(4)) } }
    var tiles by remember { mutableIntStateOf(4) }
    var focused by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<Int?>(null) }
    val players = remember { List(4) { PlayerFactory.create(context, repo.http) } }
    val focus = remember { List(4) { FocusRequester() } }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            players.forEach { it.release() }
        }
    }
    players.forEach { PauseWhenStopped(it, resumeLive = true) }

    for (i in 0 until 4) {
        val id = ids[i]
        LaunchedEffect(id, i < tiles) {
            val p = players[i]
            val ch = channels.firstOrNull { it.streamId == id }
            if (ch == null || i >= tiles) {
                p.stop()
                p.clearMediaItems()
            } else {
                p.setMediaItem(MediaItem.fromUri(repo.liveUrl(ch)))
                p.prepare()
                p.playWhenReady = true
            }
        }
    }
    LaunchedEffect(focused) { players.forEachIndexed { i, p -> p.volume = if (i == focused) 1f else 0f } }
    LaunchedEffect(tiles) {
        if (focused >= tiles) focused = 0
        delay(60)
        runCatching { focus[focused].requestFocus() }
    }

    BackHandler(onBack = onExit)

    @Composable
    fun tile(i: Int, modifier: Modifier) {
        val ch = channels.firstOrNull { it.streamId == ids[i] }
        Surface(
            onClick = { picking = i },
            modifier = modifier
                .padding(4.dp)
                .focusRequester(focus[i])
                .onFocusChanged { if (it.isFocused) focused = i }
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyUp && e.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                        tiles = if (tiles == 4) 2 else 4
                        true
                    } else false
                },
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(6.dp)),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color.Black, focusedContainerColor = Color.Black),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, Color(0xFF333333)), shape = RoundedCornerShape(6.dp)),
                focusedBorder = Border(BorderStroke(3.dp, Accent), shape = RoundedCornerShape(6.dp)),
            ),
        ) {
            Box(Modifier.fillMaxSize()) {
                if (ch != null) VideoSurfaceFor(players[i], Modifier.fillMaxSize())
                Text(
                    ch?.let { "${it.num}  ${it.name}" + if (i == focused) "  🔊" else "" } ?: "Press OK to choose a channel",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(if (ch == null) Alignment.Center else Alignment.TopStart)
                        .padding(8.dp).background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        if (tiles == 2) {
            Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                tile(0, Modifier.weight(1f).fillMaxSize())
                tile(1, Modifier.weight(1f).fillMaxSize())
            }
        } else {
            Row(Modifier.fillMaxWidth().weight(1f)) {
                tile(0, Modifier.weight(1f).fillMaxSize())
                tile(1, Modifier.weight(1f).fillMaxSize())
            }
            Row(Modifier.fillMaxWidth().weight(1f)) {
                tile(2, Modifier.weight(1f).fillMaxSize())
                tile(3, Modifier.weight(1f).fillMaxSize())
            }
        }
        Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.Center) {
            Text("Multi-view   OK change channel   ☰ ${if (tiles == 4) "2" else "4"} screens   Back exit",
                color = Dim, style = MaterialTheme.typography.labelSmall)
        }
    }

    picking?.let { i ->
        PickerDialog("Channel for screen ${i + 1}", all, { "${it.num}  ${it.name}" }, onDismiss = { picking = null },
            selected = { it.streamId == ids[i] }) { ch ->
            ids[i] = ch.streamId
            picking = null
        }
    }
}
