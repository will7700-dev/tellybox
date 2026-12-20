package com.tellybox.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.tellybox.app.App
import com.tellybox.app.data.SeriesEntity

enum class Tab(val label: String) {
    LIVE("Live TV"), GUIDE("TV Guide"), MOVIES("Movies"), SERIES("TV Series"),
    RECORDINGS("Recordings"), EDITOR("Playlist editor"), SETTINGS("Settings")
}

/** Screen state that should survive going into a player and back. */
class UiState {
    var tab by mutableStateOf(Tab.LIVE)
    var liveGroup by mutableStateOf<String?>(null)
    var guideGroup by mutableStateOf<String?>(null)
    var editorGroup by mutableStateOf<String?>(null)
    var movieCategory by mutableStateOf<String?>(null)
    var seriesCategory by mutableStateOf<String?>(null)
    var openSeries by mutableStateOf<SeriesEntity?>(null)
    var lastChannel by mutableStateOf<Int?>(null)
    var lastMovie by mutableStateOf<Int?>(null)
}

/** Something on demand to play: a movie, an episode, a catch-up programme or a recording. */
data class VodItem(val title: String, val url: String, val resumeKey: String?, val subtitle: String? = null)

sealed interface Route {
    data object Login : Route
    data object Home : Route
    data class Live(val groupId: String, val streamId: Int) : Route
    data class Vod(val items: List<VodItem>, val index: Int, val startMs: Long, val back: Route = Home) : Route
    data class MultiView(val streamIds: List<Int>, val back: Route) : Route
}

@Composable
fun AppRoot() {
    val repo = App.repo
    val ui = remember { UiState() }
    var route by remember { mutableStateOf<Route>(if (repo.prefs.loggedIn) Route.Home else Route.Login) }
    val playVod: (List<VodItem>, Int, Long) -> Unit = { items, index, start -> route = Route.Vod(items, index, start, Route.Home) }

    LaunchedEffect(Unit) { if (repo.prefs.loggedIn) repo.refreshInBackground() }

    when (val r = route) {
        Route.Login -> LoginScreen(onLoggedIn = { route = Route.Home })
        Route.Home -> HomeScreen(
            ui = ui,
            onPlayLive = { group, id -> route = Route.Live(group, id) },
            onPlayVod = playVod,
            onLoggedOut = { route = Route.Login },
        )
        is Route.Live -> LivePlayerScreen(
            groupId = r.groupId,
            startId = r.streamId,
            onExit = { last -> ui.lastChannel = last; route = Route.Home },
            onPlayVod = { items, index, start, current -> route = Route.Vod(items, index, start, Route.Live(r.groupId, current)) },
            onMultiView = { ids, current -> route = Route.MultiView(ids, Route.Live(r.groupId, current)) },
        )
        is Route.Vod -> VodPlayerScreen(r.items, r.index, r.startMs, onExit = { route = r.back })
        is Route.MultiView -> MultiViewScreen(r.streamIds, onExit = { route = r.back })
    }
}
