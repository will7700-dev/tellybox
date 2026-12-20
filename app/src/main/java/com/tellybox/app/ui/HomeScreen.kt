package com.tellybox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tellybox.app.App

@Composable
fun HomeScreen(
    ui: UiState,
    onPlayLive: (groupId: String, streamId: Int) -> Unit,
    onPlayVod: (List<VodItem>, Int, Long) -> Unit,
    onLoggedOut: () -> Unit,
) {
    val repo = App.repo
    val status by repo.status.collectAsState()
    val lock by repo.lock.collectAsState()
    val tabFocus = remember { FocusRequester() }
    val comingBack = ui.lastChannel != null || ui.lastMovie != null
    var pinFor by remember { mutableStateOf<Tab?>(null) }

    Row(Modifier.fillMaxSize()) {
        Column(
            Modifier.width(180.dp).fillMaxHeight().background(Panel).padding(horizontal = 8.dp, vertical = 12.dp)
        ) {
            Text("Tellybox", style = MaterialTheme.typography.headlineSmall, color = Accent,
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
            Tab.entries.forEach { t ->
                val needsPin = lock.settingsLocked && (t == Tab.EDITOR || t == Tab.SETTINGS)
                TvItem(
                    t.label + if (needsPin) "  🔒" else "",
                    selected = ui.tab == t,
                    modifier = if (ui.tab == t) Modifier.focusRequester(tabFocus) else Modifier,
                ) { if (needsPin) pinFor = t else ui.tab = t }
            }
            Spacer(Modifier.weight(1f))
            status?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Dim, modifier = Modifier.padding(8.dp))
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().padding(12.dp)) {
            val tab = if (lock.settingsLocked && (ui.tab == Tab.EDITOR || ui.tab == Tab.SETTINGS)) Tab.LIVE else ui.tab
            when (tab) {
                Tab.LIVE -> LiveBrowseScreen(ui, onPlayLive)
                Tab.GUIDE -> GuideScreen(ui, onPlayLive, onPlayVod)
                Tab.MOVIES -> MoviesScreen(ui, onPlayVod)
                Tab.SERIES -> SeriesScreen(ui, onPlayVod)
                Tab.RECORDINGS -> RecordingsScreen(onPlayVod)
                Tab.EDITOR -> EditorScreen(ui)
                Tab.SETTINGS -> SettingsScreen(onLoggedOut)
            }
        }
    }
    pinFor?.let { t -> PinPrompt(onDismiss = { pinFor = null }) { ui.tab = t; pinFor = null } }
    LaunchedEffect(Unit) { if (!comingBack) runCatching { tabFocus.requestFocus() } }
}
