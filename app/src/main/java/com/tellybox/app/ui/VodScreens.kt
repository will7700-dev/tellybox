package com.tellybox.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.tellybox.app.App
import com.tellybox.app.data.CatType
import com.tellybox.app.data.CategoryCount
import com.tellybox.app.data.Episode
import com.tellybox.app.data.Language
import com.tellybox.app.data.MovieEntity
import com.tellybox.app.data.MovieInfo
import com.tellybox.app.data.SeriesDetails
import com.tellybox.app.data.SeriesEntity
import kotlinx.coroutines.delay

/**
 * Category list + poster grid shared by Movies and TV Series, with the
 * English-only filter, search and parental locks.
 */
@Composable
private fun <T : Any> PosterBrowser(
    type: String,
    noun: String,
    selectedCategory: String?,
    onSelectCategory: (String?) -> Unit,
    loadCategories: suspend (englishOnly: Boolean) -> List<CategoryCount>,
    loadItems: suspend (englishOnly: Boolean, category: String?, query: String) -> List<T>,
    key: (T) -> Any,
    categoryOf: (T) -> String,
    title: (T) -> String,
    image: (T) -> String?,
    returnKey: Any?,
    onOpen: (T) -> Unit,
) {
    val repo = App.repo
    val catalogVersion by repo.catalogVersion.collectAsState()
    val lock by repo.lock.collectAsState()
    var englishOnly by remember { mutableStateOf(repo.prefs.englishOnly) }
    var query by remember { mutableStateOf("") }
    var pinFor by remember { mutableStateOf<String?>(null) }

    val categories by produceState<List<CategoryCount>?>(null, englishOnly, catalogVersion) {
        value = loadCategories(englishOnly)
    }
    val category = selectedCategory?.takeIf { id -> categories?.any { it.id == id } != false }
        ?.takeIf { !lock.isLocked(type, it) }
    val items by produceState<List<T>?>(null, englishOnly, category, query, catalogVersion, lock) {
        value = loadItems(englishOnly, category, query).filter { !lock.isLocked(type, categoryOf(it)) }
    }
    val returnFocus = remember { FocusRequester() }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FocusCard(onClick = {
                englishOnly = !englishOnly
                repo.prefs.englishOnly = englishOnly
            }, selected = true) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("English only")
                    Spacer(Modifier.width(12.dp))
                    Text(if (englishOnly) "ON" else "OFF", color = if (englishOnly) Accent else Dim,
                        style = MaterialTheme.typography.titleSmall)
                }
            }
            TvTextField("Search", query, { query = it }, Modifier.width(280.dp), placeholder = "Title")
            Spacer(Modifier.weight(1f))
            items?.let { Text("${it.size} $noun", color = Dim) }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LazyColumn(Modifier.width(220.dp).fillMaxHeight()) {
                item { TvItem("All $noun", selected = category == null) { onSelectCategory(null) } }
                items(categories ?: emptyList(), key = { it.id }) { c ->
                    val locked = lock.isLocked(type, c.id)
                    TvItem(c.name, selected = c.id == category, trailing = if (locked) "🔒" else c.cnt.toString()) {
                        if (locked) pinFor = c.id else onSelectCategory(c.id)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val list = items
                when {
                    list == null -> EmptyMessage("Loading…")
                    list.isEmpty() && englishOnly && query.isBlank() ->
                        EmptyMessage("Nothing tagged EN, ENG or English was found. Turn off \"English only\" to see everything.")
                    list.isEmpty() -> EmptyMessage("Nothing found.")
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(104.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        items(list, key = key) { item ->
                            PosterCard(title(item), image(item),
                                if (key(item) == returnKey) Modifier.focusRequester(returnFocus) else Modifier) { onOpen(item) }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(items != null) {
        if (items != null && returnKey != null) {
            delay(80)
            runCatching { returnFocus.requestFocus() }
        }
    }
    pinFor?.let { id -> PinPrompt(onDismiss = { pinFor = null }) { onSelectCategory(id); pinFor = null } }
}

@Composable
private fun PosterCard(title: String, image: String?, modifier: Modifier, onClick: () -> Unit) {
    FocusCard(onClick = onClick, modifier = modifier.fillMaxWidth(), focusedScale = 1.06f) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(PanelHigh),
                contentAlignment = Alignment.Center) {
                Text(title, textAlign = TextAlign.Center, color = Dim,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                if (image != null) {
                    AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize())
                }
            }
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(6.dp))
        }
    }
}

// ============================================================================ movies

@Composable
fun MoviesScreen(ui: UiState, onPlay: (List<VodItem>, Int, Long) -> Unit) {
    val repo = App.repo
    var detail by remember { mutableStateOf<MovieEntity?>(null) }
    PosterBrowser(
        type = CatType.VOD, noun = "movies",
        selectedCategory = ui.movieCategory, onSelectCategory = { ui.movieCategory = it },
        loadCategories = { repo.movieCategories(it) },
        loadItems = { en, cat, q -> repo.movies(en, cat, q) },
        key = { it.streamId }, categoryOf = { it.categoryId },
        title = { Language.cleanTitle(it.name) }, image = { it.icon },
        returnKey = ui.lastMovie,
    ) { detail = it }
    LaunchedEffect(Unit) { delay(500); ui.lastMovie = null }

    detail?.let { m ->
        MovieDetailDialog(m, onDismiss = { detail = null }) { start ->
            detail = null
            ui.lastMovie = m.streamId
            onPlay(listOf(VodItem(Language.cleanTitle(m.name), repo.movieUrl(m), m.streamId.toString())), 0, start)
        }
    }
}

@Composable
private fun MovieDetailDialog(m: MovieEntity, onDismiss: () -> Unit, onPlay: (Long) -> Unit) {
    val repo = App.repo
    val info by produceState<Pair<Boolean, MovieInfo?>>(false to null, m.streamId) {
        value = true to repo.movieInfo(m.streamId)
    }
    val resume = remember { repo.prefs.resumePosition(m.streamId.toString()) }
    val focus = remember { FocusRequester() }
    TvDialog(onDismiss, width = 880.dp) {
        Row {
            AsyncImage(model = info.second?.poster ?: m.icon, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.width(200.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(PanelHigh))
            Spacer(Modifier.width(24.dp))
            Column(Modifier.weight(1f)) {
                Text(Language.cleanTitle(m.name), style = MaterialTheme.typography.headlineSmall, maxLines = 2)
                val i = info.second
                val facts = listOfNotNull(i?.releaseDate?.take(4), i?.genre, i?.duration,
                    (i?.rating ?: m.rating)?.let { "★ $it" }, if (m.english) "English" else null)
                if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), color = Dim)
                Spacer(Modifier.height(12.dp))
                Text(
                    when {
                        !info.first -> "Loading details…"
                        i?.plot != null -> i.plot
                        else -> "No description available."
                    },
                    maxLines = 7, overflow = TextOverflow.Ellipsis,
                )
                i?.director?.let { Spacer(Modifier.height(8.dp)); Text("Director: $it", color = Dim, maxLines = 1) }
                i?.cast?.let { Text("Cast: $it", color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (resume > 0) {
                        TvButton("Resume from ${formatDuration(resume)}", Modifier.focusRequester(focus)) { onPlay(resume) }
                        TvButton("Play from start") { onPlay(0) }
                    } else {
                        TvButton("Play", Modifier.focusRequester(focus)) { onPlay(0) }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { delay(60); runCatching { focus.requestFocus() } }
    }
}

// ============================================================================ series

@Composable
fun SeriesScreen(ui: UiState, onPlay: (List<VodItem>, Int, Long) -> Unit) {
    val repo = App.repo
    val open = ui.openSeries
    if (open != null) {
        SeriesDetailScreen(open, onBack = { ui.openSeries = null }, onPlay = onPlay)
        return
    }
    PosterBrowser(
        type = CatType.SERIES, noun = "series",
        selectedCategory = ui.seriesCategory, onSelectCategory = { ui.seriesCategory = it },
        loadCategories = { repo.seriesCategories(it) },
        loadItems = { en, cat, q -> repo.series(en, cat, q) },
        key = { it.seriesId }, categoryOf = { it.categoryId },
        title = { Language.cleanTitle(it.name) }, image = { it.cover },
        returnKey = null,
    ) { ui.openSeries = it }
}

@Composable
private fun SeriesDetailScreen(s: SeriesEntity, onBack: () -> Unit, onPlay: (List<VodItem>, Int, Long) -> Unit) {
    val repo = App.repo
    val details by produceState<Pair<Boolean, SeriesDetails?>>(false to null, s.seriesId) {
        value = true to repo.seriesInfo(s.seriesId)
    }
    var season by remember { mutableIntStateOf(-1) }
    val d = details.second
    val seasons = d?.seasons ?: emptyList()
    val currentSeason = if (season in seasons) season else seasons.firstOrNull() ?: -1
    val episodes = d?.episodes?.get(currentSeason) ?: emptyList()
    val firstFocus = remember { FocusRequester() }
    val title = Language.cleanTitle(s.name)

    BackHandler(onBack = onBack)

    fun play(index: Int) {
        val items = episodes.map { e ->
            VodItem("$title  S${e.season}E${e.number}  ${e.title}", repo.episodeUrl(e), "ep_${e.id}")
        }
        onPlay(items, index, repo.prefs.resumePosition("ep_${episodes[index].id}"))
    }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.width(220.dp)) {
            AsyncImage(model = d?.cover ?: s.cover, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(PanelHigh))
            Spacer(Modifier.height(12.dp))
            TvButton("◀ Back", onClick = onBack)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 2)
            val facts = listOfNotNull(s.year ?: d?.releaseDate?.take(4), d?.genre ?: s.genre,
                (d?.rating ?: s.rating)?.let { "★ $it" }, if (seasons.isNotEmpty()) "${seasons.size} seasons" else null)
            if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), color = Dim)
            Text(d?.plot ?: s.plot ?: if (!details.first) "Loading…" else "", maxLines = 3, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
            if (details.first && seasons.isEmpty()) {
                Text("No episodes are available for this series.", color = Dim)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                items(seasons) { n ->
                    FocusCard(onClick = { season = n }, selected = n == currentSeason) {
                        Text(if (n == 0) "Specials" else "Season $n", modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            color = if (n == currentSeason) Accent else androidx.compose.ui.graphics.Color.White)
                    }
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(episodes, key = { _, e -> e.id }) { i, e ->
                    EpisodeRow(e, if (i == 0) Modifier.focusRequester(firstFocus) else Modifier) { play(i) }
                }
            }
        }
    }
    LaunchedEffect(details.first) {
        if (details.first && episodes.isNotEmpty()) { delay(80); runCatching { firstFocus.requestFocus() } }
    }
}

@Composable
private fun EpisodeRow(e: Episode, modifier: Modifier, onClick: () -> Unit) {
    val resume = remember(e.id) { App.repo.prefs.resumePosition("ep_${e.id}") }
    FocusCard(onClick = onClick, modifier = modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("E${e.number}", color = Accent, modifier = Modifier.width(52.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                e.plot?.let { Text(it, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
            }
            Text(listOfNotNull(e.duration, if (resume > 0) "resume ${formatDuration(resume)}" else null).joinToString("  ·  "),
                color = Dim, style = MaterialTheme.typography.bodySmall)
        }
    }
}
