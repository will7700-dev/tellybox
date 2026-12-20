@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tellybox.app.ui

import android.content.Context
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import kotlinx.coroutines.launch
import com.tellybox.app.data.RecStatus
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tellybox.app.App
import com.tellybox.app.data.Channel
import com.tellybox.app.data.GroupIds
import com.tellybox.app.data.Language
import com.tellybox.app.data.Programme
import com.tellybox.app.data.USER_AGENT
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.Locale

/** Picture-in-picture: the activity reports mode changes here, the live player reads them. */
object PipController {
    var inPip by mutableStateOf(false)
    /** True while the live player is on screen (pressing Home then enters PiP). */
    var liveActive = false

    fun supported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 26 && context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun enter(activity: Activity): Boolean {
        if (!supported(activity) || Build.VERSION.SDK_INT < 26) return false
        return try {
            activity.enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        } catch (e: Exception) { false }
    }
}

/** Pauses a player while the app is in the background (and not in picture-in-picture). */
@Composable
fun PauseWhenStopped(player: ExoPlayer, resumeLive: Boolean) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        var wasPlaying = false
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    wasPlaying = player.playWhenReady
                    if (resumeLive) player.stop() else player.pause()
                }
                Lifecycle.Event.ON_START -> if (wasPlaying) {
                    if (resumeLive) player.prepare()
                    player.play()
                }
                else -> {}
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
}

object PlayerFactory {
    fun create(context: Context, http: OkHttpClient): ExoPlayer {
        val dataSource = OkHttpDataSource.Factory(http).setUserAgent(USER_AGENT)
        val mediaSources = DefaultMediaSourceFactory(context).setDataSourceFactory(dataSource)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 2_000, 4_000)
            .build()
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        return ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(mediaSources)
            .setLoadControl(loadControl)
            .build()
    }
}

@Composable
fun VideoSurfaceFor(player: ExoPlayer, modifier: Modifier = Modifier) = VideoSurface(player, modifier)

@Composable
private fun VideoSurface(player: ExoPlayer, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                useController = false
                isFocusable = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                setKeepContentOnPlayerReset(true)
            }
        },
        modifier = modifier,
    )
}

private fun digitOf(code: Int): Int? = when (code) {
    in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> code - AndroidKeyEvent.KEYCODE_0
    in AndroidKeyEvent.KEYCODE_NUMPAD_0..AndroidKeyEvent.KEYCODE_NUMPAD_9 -> code - AndroidKeyEvent.KEYCODE_NUMPAD_0
    else -> null
}

private fun describeError(e: PlaybackException): String = when (e.errorCode) {
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The provider refused the stream (bad HTTP status)"
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Network problem, retrying…"
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "Unsupported stream format. Try the other stream format in Settings."
    else -> "Playback error: ${e.errorCodeName}"
}

// ============================================================================ live TV

@Composable
fun LivePlayerScreen(
    groupId: String,
    startId: Int,
    onExit: (Int) -> Unit,
    onPlayVod: (items: List<VodItem>, index: Int, startMs: Long, currentChannel: Int) -> Unit,
    onMultiView: (ids: List<Int>, currentChannel: Int) -> Unit,
) {
    val repo = App.repo
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val channels by repo.channels.collectAsState()
    val groups by repo.groups.collectAsState()
    val lock by repo.lock.collectAsState()
    val recordings by repo.recordings.collectAsState()
    val epgVersion by repo.epgVersion.collectAsState()
    val now = rememberNow(15_000)
    val inPip = PipController.inPip

    val list = remember(groupId, channels, groups, lock) {
        repo.channelsIn(groupId, channels, groups, lock = lock).ifEmpty { repo.channelsIn(GroupIds.ALL, channels, groups, lock = lock) }
    }
    var currentId by remember { mutableIntStateOf(startId) }
    var previousId by remember { mutableIntStateOf(startId) }
    val current = channels.firstOrNull { it.streamId == currentId }
    val nowNext by produceState<Pair<Programme?, Programme?>>(null to null, current?.streamId, current?.epgId, current?.epgShiftMin, epgVersion, now / 60_000) {
        value = current?.let { repo.nowNext(it, System.currentTimeMillis()) } ?: (null to null)
    }
    val activeRecording = recordings.firstOrNull { it.streamId == currentId && it.status == RecStatus.RECORDING }

    val player = remember { PlayerFactory.create(context, repo.http) }
    var error by remember { mutableStateOf<String?>(null) }
    var failures by remember { mutableIntStateOf(0) }
    var showInfo by remember { mutableStateOf(true) }
    var infoToken by remember { mutableIntStateOf(0) }
    var showList by remember { mutableStateOf(false) }
    var showTracks by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var digits by remember { mutableStateOf("") }
    val rootFocus = remember { FocusRequester() }

    fun switchTo(id: Int) {
        if (id != currentId) {
            previousId = currentId
            currentId = id
        }
    }

    fun step(delta: Int) {
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.streamId == currentId }
        val j = if (i < 0) 0 else (i + delta + list.size) % list.size
        switchTo(list[j].streamId)
    }

    fun startOver() {
        val ch = current ?: return
        val p = nowNext.first
        if (p == null || !repo.canCatchUp(ch, p)) {
            toast = "Catch-up is not available for this channel"
            return
        }
        onPlayVod(listOf(VodItem("${ch.name}: ${p.title}", repo.catchupUrl(ch, p), null)), 0, 0, currentId)
    }

    fun record() {
        val ch = current ?: return
        if (activeRecording != null) {
            scope.launch { repo.stopRecording(activeRecording.id) }
            toast = "Recording stopped"
            return
        }
        val p = nowNext.first
        val stop = p?.stop ?: (System.currentTimeMillis() + 60 * 60_000L)
        scope.launch { repo.scheduleRecording(ch, p?.title ?: ch.name, System.currentTimeMillis(), stop) }
        toast = "Recording until ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(stop))}"
    }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        PipController.liveActive = true
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition()
                    player.prepare()
                } else {
                    error = describeError(e)
                    failures++
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    error = null
                    failures = 0
                }
            }
        }
        player.addListener(listener)
        onDispose {
            PipController.liveActive = false
            view.keepScreenOn = false
            player.removeListener(listener)
            player.release()
        }
    }
    PauseWhenStopped(player, resumeLive = true)

    LaunchedEffect(currentId, channels.isNotEmpty()) {
        val ch = channels.firstOrNull { it.streamId == currentId } ?: return@LaunchedEffect
        error = null
        failures = 0
        player.setMediaItem(MediaItem.fromUri(repo.liveUrl(ch)))
        player.prepare()
        player.playWhenReady = true
        showInfo = true
        infoToken++
    }
    LaunchedEffect(failures) {
        if (failures in 1..30) {
            delay(if (failures < 3) 2_000L else 5_000L)
            player.prepare()
            player.playWhenReady = true
        }
    }
    LaunchedEffect(infoToken) {
        if (showInfo) {
            delay(5_000)
            showInfo = false
        }
    }
    LaunchedEffect(toast) { if (toast != null) { delay(3_000); toast = null } }
    LaunchedEffect(digits) {
        if (digits.isEmpty()) return@LaunchedEffect
        delay(1_500)
        val n = digits.toIntOrNull()
        val target = list.firstOrNull { it.num == n }
            ?: repo.channelsIn(GroupIds.ALL, channels, groups, lock = lock).firstOrNull { it.num == n }
        if (target != null) switchTo(target.streamId) else toast = "No channel $n"
        digits = ""
    }
    LaunchedEffect(showList, showTracks, showMenu) {
        if (!showList && !showTracks && !showMenu) runCatching { rootFocus.requestFocus() }
    }

    BackHandler {
        when {
            showList -> showList = false
            showInfo -> showInfo = false
            else -> onExit(currentId)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onKeyEvent { e ->
                if (showList || showTracks || showMenu) return@onKeyEvent false
                val code = e.nativeKeyEvent.keyCode
                val invert = repo.prefs.invertChannelKeys
                val down = e.type == KeyEventType.KeyDown
                val up = e.type == KeyEventType.KeyUp
                when {
                    code == AndroidKeyEvent.KEYCODE_DPAD_UP || code == AndroidKeyEvent.KEYCODE_CHANNEL_UP ->
                        { if (down) step(if (invert) -1 else 1); true }
                    code == AndroidKeyEvent.KEYCODE_DPAD_DOWN || code == AndroidKeyEvent.KEYCODE_CHANNEL_DOWN ->
                        { if (down) step(if (invert) 1 else -1); true }
                    // Open on key-up so the release does not "click" the newly focused item.
                    code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER ||
                        code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER || code == AndroidKeyEvent.KEYCODE_DPAD_LEFT ->
                        { if (up) showList = true; true }
                    code == AndroidKeyEvent.KEYCODE_MENU -> { if (up) showMenu = true; true }
                    code == AndroidKeyEvent.KEYCODE_DPAD_RIGHT || code == AndroidKeyEvent.KEYCODE_INFO ->
                        { if (down) { showInfo = true; infoToken++ }; true }
                    code == AndroidKeyEvent.KEYCODE_LAST_CHANNEL -> { if (down) switchTo(previousId); true }
                    code == AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) startOver(); true }
                    code == AndroidKeyEvent.KEYCODE_MEDIA_RECORD -> { if (down) record(); true }
                    code == AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (down) { if (player.isPlaying) player.pause() else { player.prepare(); player.play() } }
                        true
                    }
                    digitOf(code) != null -> { if (down) digits = (digits + digitOf(code)).takeLast(5); true }
                    else -> false
                }
            }
    ) {
        VideoSurface(player, Modifier.fillMaxSize())

        if (!inPip) {
            if (showInfo && current != null && !showList) LiveInfoBar(current, nowNext, now, activeRecording != null,
                current.tvArchive)

            if (digits.isNotEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.TopEnd) {
                    Text(digits, style = MaterialTheme.typography.displayMedium,
                        modifier = Modifier.background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(horizontal = 24.dp, vertical = 8.dp))
                }
            }
            if (activeRecording != null && !showInfo) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopStart) {
                    Text("● REC", color = ErrorRed, style = MaterialTheme.typography.titleMedium)
                }
            }
            (toast ?: error)?.let {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(it, color = Color.White,
                        modifier = Modifier.background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(20.dp))
                }
            }
            if (showList) {
                LiveChannelPanel(list, currentId, now, epgVersion) { id ->
                    switchTo(id)
                    showList = false
                }
            }
        }
    }
    if (showTracks) TracksDialog(player) { showTracks = false }
    if (showMenu && current != null) {
        val activity = context as? Activity
        val actions = buildList<Pair<String, () -> Unit>> {
            add("Channel list" to { showMenu = false; showList = true })
            add("Previous channel" to { showMenu = false; switchTo(previousId) })
            if (current.tvArchive) add("Start this programme over (catch-up)" to { showMenu = false; startOver() })
            add((if (activeRecording != null) "Stop recording" else "Record this programme") to { showMenu = false; record() })
            add("Audio & subtitles" to { showMenu = false; showTracks = true })
            add("Multi-view" to { showMenu = false; onMultiView(listOf(currentId), currentId) })
            if (activity != null && PipController.supported(context)) {
                add("Picture-in-picture" to { showMenu = false; PipController.enter(activity) })
            }
            add((if (current.favorite) "Remove from favourites" else "Add to favourites") to {
                showMenu = false
                scope.launch { repo.editChannel(current.streamId) { it.copy(favorite = !it.favorite) } }
            })
        }
        ActionDialog("${current.num}  ${current.name}", nowNext.first?.title, actions) { showMenu = false }
    }
}

@Composable
private fun LiveInfoBar(ch: Channel, nowNext: Pair<Programme?, Programme?>, now: Long, recording: Boolean, catchUp: Boolean) {
    val time = rememberTimeFormat()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                .padding(start = 48.dp, end = 48.dp, top = 48.dp, bottom = 32.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ch.num.toString(), style = MaterialTheme.typography.headlineMedium, color = Accent)
                Spacer(Modifier.width(16.dp))
                Logo(ch.logo, Modifier.size(width = 72.dp, height = 48.dp))
                Spacer(Modifier.width(16.dp))
                Text(ch.name, style = MaterialTheme.typography.headlineSmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (recording) Text("● REC   ", color = ErrorRed, style = MaterialTheme.typography.titleMedium)
                Text(time(now), style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.height(12.dp))
            val cur = nowNext.first
            if (cur != null) {
                Row {
                    Text("${time(cur.start)} – ${time(cur.stop)}", color = Dim, modifier = Modifier.width(170.dp))
                    Text(cur.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                ProgressLine(cur.progress(now))
                cur.description?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = Dim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text("No programme information", color = Dim)
            }
            nowNext.second?.let { next ->
                Spacer(Modifier.height(8.dp))
                Row {
                    Text("Next  ${time(next.start)}", color = Dim, modifier = Modifier.width(170.dp))
                    Text(next.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("▲▼ channel   OK channel list   ☰ menu: record, multi-view, PiP" + if (catchUp) "   ⏪ start over" else "",
                color = Dim, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun LiveChannelPanel(list: List<Channel>, currentId: Int, now: Long, epgVersion: Int, onSelect: (Int) -> Unit) {
    val index = list.indexOfFirst { it.streamId == currentId }.coerceAtLeast(0)
    val state = rememberLazyListState((index - 4).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    Box(
        Modifier
            .fillMaxHeight()
            .width(560.dp)
            .background(Color(0xEE0E1116))
            .padding(12.dp)
    ) {
        LazyColumn(state = state) {
            itemsIndexed(list, key = { _, c -> c.streamId }) { i, ch ->
                ChannelRow(ch, now, epgVersion, selected = ch.streamId == currentId,
                    modifier = if (i == index) Modifier.focusRequester(focus) else Modifier) { onSelect(ch.streamId) }
            }
        }
    }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { focus.requestFocus() }
    }
}

/** Lets the viewer pick audio and subtitle tracks. */
@Composable
fun TracksDialog(player: ExoPlayer, onDismiss: () -> Unit) {
    data class Option(val label: String, val type: Int, val group: Tracks.Group?, val index: Int, val selected: Boolean)

    val options = remember {
        val out = ArrayList<Option>()
        val tracks = player.currentTracks
        for (type in listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)) {
            val name = if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitles"
            if (type == C.TRACK_TYPE_TEXT) {
                val anyText = tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
                out += Option("$name: off", type, null, -1, !anyText)
            }
            tracks.groups.filter { it.type == type }.forEach { g ->
                for (i in 0 until g.length) {
                    if (!g.isTrackSupported(i)) continue
                    val f = g.getTrackFormat(i)
                    val lang = f.language?.let { Locale(it).displayLanguage.ifBlank { it } } ?: "Unknown"
                    val extra = listOfNotNull(f.label, f.sampleMimeType?.substringAfter('/'),
                        if (f.channelCount > 0) "${f.channelCount}ch" else null).joinToString(" · ")
                    out += Option("$name: $lang  $extra", type, g, i, g.isTrackSelected(i))
                }
            }
        }
        out
    }
    if (options.isEmpty()) {
        ConfirmDialog("Tracks", "This stream has no selectable audio or subtitle tracks.", "OK", onDismiss, onDismiss)
        return
    }
    PickerDialog("Audio & subtitles", options, { (if (it.selected) "✓ " else "   ") + it.label }, onDismiss,
        selected = { it.selected }) { o ->
        val params = player.trackSelectionParameters.buildUpon()
        if (o.group == null) {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            params.setTrackTypeDisabled(o.type, false)
            params.setOverrideForType(TrackSelectionOverride(o.group.mediaTrackGroup, o.index))
        }
        player.trackSelectionParameters = params.build()
        onDismiss()
    }
}

// ============================================================================ on demand

/** Plays movies, episodes (moving on to the next one), catch-up programmes and recordings. */
@Composable
fun VodPlayerScreen(items: List<VodItem>, startIndex: Int, startMs: Long, onExit: () -> Unit) {
    val repo = App.repo
    val context = LocalContext.current
    val view = LocalView.current
    val player = remember { PlayerFactory.create(context, repo.http) }
    val rootFocus = remember { FocusRequester() }
    var index by remember { mutableIntStateOf(startIndex) }
    val item = items[index]
    var overlay by remember { mutableStateOf(true) }
    var overlayToken by remember { mutableIntStateOf(0) }
    var position by remember { mutableLongStateOf(startMs) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var showTracks by remember { mutableStateOf(false) }
    val currentItem by rememberUpdatedState(item)
    val currentIndex by rememberUpdatedState(index)

    fun savePosition() {
        val key = currentItem.resumeKey ?: return
        val d = player.duration
        val p = player.currentPosition
        if (d > 0 && p > d - 3 * 60_000L) repo.prefs.setResumePosition(key, 0)
        else if (p > 30_000L) repo.prefs.setResumePosition(key, p)
    }

    fun poke() {
        overlay = true
        overlayToken++
    }

    fun seekBy(ms: Long) {
        val d = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.seekTo((player.currentPosition + ms).coerceIn(0, d))
        position = player.currentPosition
        poke()
    }

    fun goTo(i: Int) {
        savePosition()
        if (i !in items.indices) { onExit(); return }
        index = i
        val start = items[i].resumeKey?.let { repo.prefs.resumePosition(it) } ?: 0L
        player.setMediaItem(MediaItem.fromUri(items[i].url), start)
        player.prepare()
        player.playWhenReady = true
        poke()
    }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) { error = describeError(e) }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) error = null
                if (state == Player.STATE_ENDED) {
                    currentItem.resumeKey?.let { repo.prefs.setResumePosition(it, 0) }
                    goTo(currentIndex + 1)
                }
            }
        }
        player.addListener(listener)
        player.setMediaItem(MediaItem.fromUri(item.url), startMs)
        player.prepare()
        player.playWhenReady = true
        onDispose {
            savePosition()
            view.keepScreenOn = false
            player.removeListener(listener)
            player.release()
        }
    }
    PauseWhenStopped(player, resumeLive = false)
    LaunchedEffect(Unit) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0)
            delay(500)
        }
    }
    LaunchedEffect(Unit) {
        while (true) { delay(15_000); savePosition() }
    }
    LaunchedEffect(overlayToken, playing) {
        if (overlay && playing) { delay(4_000); overlay = false }
    }
    LaunchedEffect(showTracks) { if (!showTracks) runCatching { rootFocus.requestFocus() } }

    BackHandler {
        if (overlay && playing) overlay = false else onExit()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onKeyEvent { e ->
                if (showTracks) return@onKeyEvent false
                val code = e.nativeKeyEvent.keyCode
                val down = e.type == KeyEventType.KeyDown
                val repeat = e.nativeKeyEvent.repeatCount
                when (code) {
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER,
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKeyEvent.KEYCODE_SPACE -> {
                        if (down && repeat == 0) {
                            if (player.isPlaying) player.pause() else player.play()
                            poke()
                        }
                        true
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) { player.play(); poke() }; true }
                    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) { player.pause(); poke() }; true }
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> { if (down) seekBy(if (repeat > 3) -60_000 else -10_000); true }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) seekBy(if (repeat > 3) 60_000 else 10_000); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) seekBy(-30_000); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) seekBy(30_000); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_NEXT -> { if (down && index < items.lastIndex) goTo(index + 1); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (down && index > 0) goTo(index - 1); true }
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> { if (down) poke(); true }
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN, AndroidKeyEvent.KEYCODE_MENU -> { if (down) showTracks = true; true }
                    else -> false
                }
            }
    ) {
        VideoSurface(player, Modifier.fillMaxSize())
        error?.let {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(it, modifier = Modifier.background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(20.dp))
            }
        }
        if (overlay || !playing) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                        .padding(start = 48.dp, end = 48.dp, top = 48.dp, bottom = 32.dp)
                ) {
                    Text(item.title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    item.subtitle?.let { Text(it, color = Dim) }
                    Spacer(Modifier.height(12.dp))
                    ProgressLine(if (duration > 0) position.toFloat() / duration else 0f)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text((if (playing) "▶  " else if (buffering) "…  " else "⏸  ") + formatDuration(position))
                        Text(if (duration > 0) "-" + formatDuration(duration - position) + " / " + formatDuration(duration) else "")
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("OK play/pause   ◀ ▶ seek 10s (hold for 1 min)   ▼ audio & subtitles" +
                        if (items.size > 1) "   ⏭ next episode" else "",
                        color = Dim, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    if (showTracks) TracksDialog(player) { showTracks = false }
}
