package com.tellybox.app.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.TimeZone
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A live channel with the user's edits applied. */
data class Channel(
    val streamId: Int,
    val num: Int,
    val name: String,
    val originalName: String,
    val logo: String?,
    val groupId: String,
    val originalGroupId: String,
    /** EPG id actually used (after edits), null = no guide. */
    val epgId: String?,
    val providerEpgId: String?,
    val epgOverridden: Boolean,
    val epgShiftMin: Int,
    val hidden: Boolean,
    val favorite: Boolean,
    val tvArchive: Boolean,
    val archiveDays: Int,
    val sort: Int,
)

data class Group(
    val id: String,
    val name: String,
    val originalName: String,
    val hidden: Boolean,
    val sort: Int,
    val virtual: Boolean = false,
    val locked: Boolean = false,
)

/** Parental lock state. Locks only apply once a PIN is set, until the PIN is entered. */
data class LockState(val locked: Set<String>, val hasPin: Boolean, val unlocked: Boolean, val lockSettings: Boolean) {
    val active: Boolean get() = hasPin && !unlocked
    fun isLocked(type: String, id: String) = active && "$type:$id" in locked
    val settingsLocked: Boolean get() = active && lockSettings
}

object CatType {
    const val LIVE = "live"
    const val VOD = "vod"
    const val SERIES = "series"
}

data class Programme(val title: String, val description: String?, val start: Long, val stop: Long) {
    fun isLive(now: Long) = now in start until stop
    fun progress(now: Long) = ((now - start).toFloat() / (stop - start).coerceAtLeast(1)).coerceIn(0f, 1f)
}

object GroupIds {
    const val ALL = "__all"
    const val FAVORITES = "__fav"
}

class Repository(private val context: Context) {
    val prefs = Prefs(context)
    val db = AppDb.create(context)
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val epgHttp = http.newBuilder().readTimeout(5, TimeUnit.MINUTES).build()
    val xtream = XtreamClient(http)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Progress / error line shown in the UI. */
    val status = MutableStateFlow<String?>(null)
    /** Bumped whenever the guide data changes, so screens reload programmes. */
    val epgVersion = MutableStateFlow(0)
    /** Bumped whenever the playlist (channels, movies) is reloaded. */
    val catalogVersion = MutableStateFlow(0)

    private val playlistMutex = Mutex()
    private val epgMutex = Mutex()

    val lock = MutableStateFlow(LockState(prefs.lockedCategories, prefs.pinHash.isNotEmpty(), false, prefs.lockSettings))

    private fun hash(pin: String): String =
        MessageDigest.getInstance("SHA-256").digest(("tellybox:" + pin).toByteArray()).joinToString("") { "%02x".format(it) }

    fun checkPin(pin: String): Boolean = prefs.pinHash.isNotEmpty() && hash(pin) == prefs.pinHash

    /** Unlocks locked content until the app is restarted. */
    fun unlock(pin: String): Boolean {
        if (!checkPin(pin)) return false
        lock.value = lock.value.copy(unlocked = true)
        return true
    }

    fun relock() { lock.value = lock.value.copy(unlocked = false) }

    fun setPin(pin: String?) {
        prefs.pinHash = if (pin.isNullOrEmpty()) "" else hash(pin)
        lock.value = lock.value.copy(hasPin = prefs.pinHash.isNotEmpty(), unlocked = false)
    }

    fun setCategoryLocked(type: String, id: String, locked: Boolean) {
        val key = "$type:$id"
        val set = prefs.lockedCategories.toMutableSet().apply { if (locked) add(key) else remove(key) }
        prefs.lockedCategories = set
        lock.value = lock.value.copy(locked = set)
    }

    fun setLockSettings(v: Boolean) {
        prefs.lockSettings = v
        lock.value = lock.value.copy(lockSettings = v)
    }

    val account: Account?
        get() = if (prefs.loggedIn) Account(prefs.server, prefs.username, prefs.password) else null

    // ---------------------------------------------------------------- live channels

    val groups: StateFlow<List<Group>> =
        combine(db.catalog().categories("live"), db.edits().groupEdits()) { cats, edits ->
            val byId = edits.associateBy { it.categoryId }
            cats.map { c ->
                val e = byId[c.id]
                Group(c.id, e?.customName ?: c.name, c.name, e?.hidden ?: false, e?.sortIndex ?: c.position)
            }.sortedBy { it.sort }
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    val channels: StateFlow<List<Channel>> =
        combine(db.catalog().channels(), db.edits().channelEdits()) { chans, edits ->
            val byId = edits.associateBy { it.streamId }
            chans.map { c ->
                val e = byId[c.streamId]
                val epg = when (val o = e?.epgOverride) {
                    null -> c.epgChannelId
                    "" -> null
                    else -> o
                }
                Channel(
                    streamId = c.streamId, num = c.num,
                    name = e?.customName ?: c.name, originalName = c.name, logo = c.logo,
                    groupId = e?.customCategoryId ?: c.categoryId, originalGroupId = c.categoryId,
                    epgId = epg, providerEpgId = c.epgChannelId, epgOverridden = e?.epgOverride != null,
                    epgShiftMin = e?.epgShiftMin ?: 0,
                    hidden = e?.hidden ?: false, favorite = e?.favorite ?: false,
                    tvArchive = c.tvArchive, archiveDays = c.archiveDays,
                    sort = e?.sortIndex ?: c.position,
                )
            }
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Groups to show while watching/browsing: Favourites, All, then non-hidden, non-empty groups. */
    fun visibleGroups(groups: List<Group>, channels: List<Channel>, lock: LockState = this.lock.value): List<Group> {
        val out = ArrayList<Group>()
        val lockedIds = groups.filter { lock.isLocked(CatType.LIVE, it.id) }.map { it.id }.toHashSet()
        if (channels.any { it.favorite && !it.hidden && it.groupId !in lockedIds }) {
            out += Group(GroupIds.FAVORITES, "★ Favourites", "Favourites", false, -2, virtual = true)
        }
        out += Group(GroupIds.ALL, "All channels", "All channels", false, -1, virtual = true)
        val used = channels.asSequence().filter { !it.hidden }.map { it.groupId }.toHashSet()
        out += groups.filter { !it.hidden && it.id in used }.map { if (it.id in lockedIds) it.copy(locked = true) else it }
        return out
    }

    fun channelsIn(
        groupId: String?, channels: List<Channel>, groups: List<Group>, includeHidden: Boolean = false,
        lock: LockState? = this.lock.value,
    ): List<Channel> {
        val groupOrder = HashMap<String, Int>().apply { groups.forEachIndexed { i, g -> put(g.id, i) } }
        val lockedGroups = if (lock == null) emptySet() else groups.filter { lock.isLocked(CatType.LIVE, it.id) }.map { it.id }.toHashSet()
        val hiddenGroups = groups.filter { it.hidden }.map { it.id }.toHashSet() + lockedGroups
        if (groupId != null && groupId in lockedGroups) return emptyList()
        val byGroupThenSort = compareBy<Channel>({ groupOrder[it.groupId] ?: Int.MAX_VALUE }, { it.sort })
        return when (groupId) {
            null, GroupIds.ALL -> channels.filter { !it.hidden && it.groupId !in hiddenGroups }.sortedWith(byGroupThenSort)
            GroupIds.FAVORITES -> channels.filter { it.favorite && !it.hidden }.sortedWith(byGroupThenSort)
            else -> channels.filter { it.groupId == groupId && (includeHidden || !it.hidden) }.sortedBy { it.sort }
        }
    }

    // ---------------------------------------------------------------- guide

    suspend fun programmes(ch: Channel, from: Long, to: Long) = programmesFor(ch.epgId, ch.epgShiftMin, from, to)

    suspend fun programmesFor(epgId: String?, shiftMin: Int, from: Long, to: Long): List<Programme> {
        if (epgId.isNullOrBlank()) return emptyList()
        val shift = shiftMin * 60_000L
        return withContext(Dispatchers.IO) {
            db.epg().range(epgId.lowercase(), from - shift, to - shift)
                .map { Programme(it.title, it.description, it.start + shift, it.stop + shift) }
        }
    }

    suspend fun nowNext(epgId: String?, shiftMin: Int, now: Long): Pair<Programme?, Programme?> {
        val list = programmesFor(epgId, shiftMin, now, now + 8 * 3_600_000L)
        val current = list.firstOrNull { it.isLive(now) }
        val next = list.firstOrNull { it.start >= (current?.stop ?: now) }
        return current to next
    }

    suspend fun nowNext(ch: Channel, now: Long) = nowNext(ch.epgId, ch.epgShiftMin, now)

    suspend fun searchEpgChannels(q: String) = withContext(Dispatchers.IO) { db.epg().searchChannels(q.trim()) }

    // ---------------------------------------------------------------- edits

    suspend fun editChannel(streamId: Int, change: (ChannelEdit) -> ChannelEdit) = withContext(Dispatchers.IO) {
        val dao = db.edits()
        val updated = change(dao.channelEdit(streamId) ?: ChannelEdit(streamId))
        if (updated.isDefault()) dao.deleteChannelEdit(streamId) else dao.upsertChannelEdits(listOf(updated))
    }

    suspend fun editGroup(groupId: String, change: (GroupEdit) -> GroupEdit) = withContext(Dispatchers.IO) {
        val dao = db.edits()
        dao.upsertGroupEdits(listOf(change(dao.groupEdit(groupId) ?: GroupEdit(groupId))))
    }

    /** Moves a channel one place up (-1) or down (+1) inside its group. */
    suspend fun moveChannel(streamId: Int, delta: Int) = withContext(Dispatchers.IO) {
        val ch = channels.value.firstOrNull { it.streamId == streamId } ?: return@withContext
        val list = channelsIn(ch.groupId, channels.value, groups.value, includeHidden = true).toMutableList()
        val i = list.indexOfFirst { it.streamId == streamId }
        val j = i + delta
        if (i < 0 || j !in list.indices) return@withContext
        list.add(j, list.removeAt(i))
        val existing = db.edits().allChannelEdits().associateBy { it.streamId }
        db.edits().upsertChannelEdits(list.mapIndexed { idx, c ->
            (existing[c.streamId] ?: ChannelEdit(c.streamId)).copy(sortIndex = idx)
        })
    }

    suspend fun moveGroup(groupId: String, delta: Int) = withContext(Dispatchers.IO) {
        val list = groups.value.toMutableList()
        val i = list.indexOfFirst { it.id == groupId }
        val j = i + delta
        if (i < 0 || j !in list.indices) return@withContext
        list.add(j, list.removeAt(i))
        val existing = db.edits().allGroupEdits().associateBy { it.categoryId }
        db.edits().upsertGroupEdits(list.mapIndexed { idx, g ->
            (existing[g.id] ?: GroupEdit(g.id)).copy(sortIndex = idx)
        })
    }

    // ---------------------------------------------------------------- account & loading

    suspend fun login(server: String, username: String, password: String): AuthInfo = withContext(Dispatchers.IO) {
        if (username.isBlank() || password.isBlank()) throw XtreamException("Enter the username and password")
        val acc = Account(xtream.normalizeServer(server), username.trim(), password.trim())
        val info = xtream.authenticate(acc)
        prefs.server = acc.server
        prefs.username = acc.username
        prefs.password = acc.password
        prefs.expDate = info.expDate
        prefs.maxConnections = info.maxConnections
        prefs.serverTimezone = info.timezone
        info
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        db.recordings().active().forEach { RecordingScheduler.cancel(context, it.id) }
        prefs.clearAll()
        lock.value = LockState(emptySet(), false, false, false)
        db.clearAllTables()
        catalogVersion.value++
        epgVersion.value++
    }

    fun refreshInBackground(force: Boolean = false, playlist: Boolean = true, epg: Boolean = true) {
        scope.launch {
            val now = System.currentTimeMillis()
            if (playlist && (force || now - prefs.lastPlaylistRefresh > 24 * 3_600_000L)) {
                try { refreshPlaylist() } catch (e: Exception) { showError("Playlist update failed", e) }
            }
            if (epg && (force || now - prefs.lastEpgRefresh > 12 * 3_600_000L)) {
                try { refreshEpg() } catch (e: Exception) { showError("TV guide update failed", e) }
            }
        }
    }

    private fun showError(what: String, e: Exception) {
        Log.w("Tellybox", what, e)
        status.value = "$what: ${e.message ?: e.javaClass.simpleName}"
        scope.launch { delay(10_000); if (status.value?.startsWith(what) == true) status.value = null }
    }

    suspend fun refreshPlaylist() = playlistMutex.withLock {
        withContext(Dispatchers.IO) {
            val a = account ?: return@withContext
            try {
                status.value = "Loading channel groups…"
                val liveCats = ArrayList<CategoryEntity>()
                xtream.objects(a, "get_live_categories") { m ->
                    val id = m["category_id"] ?: return@objects
                    liveCats += CategoryEntity("live", id, m["category_name"]?.trim().orEmpty().ifEmpty { "Group $id" }, liveCats.size)
                }

                status.value = "Loading channels…"
                val known = liveCats.map { it.id }.toHashSet()
                val chans = ArrayList<ChannelEntity>()
                xtream.objects(a, "get_live_streams") { m ->
                    val id = m.int("stream_id") ?: return@objects
                    val cat = m["category_id"]?.takeIf { it in known } ?: "0"
                    chans += ChannelEntity(
                        streamId = id,
                        num = m.int("num") ?: (chans.size + 1),
                        name = m["name"]?.trim().orEmpty().ifEmpty { "Channel $id" },
                        logo = m["stream_icon"]?.takeIf { it.startsWith("http") },
                        categoryId = cat,
                        epgChannelId = m["epg_channel_id"]?.trim()?.takeIf { it.isNotEmpty() },
                        tvArchive = m["tv_archive"] == "1",
                        archiveDays = m.int("tv_archive_duration") ?: 0,
                        position = chans.size,
                    )
                }
                if ("0" !in known && chans.any { it.categoryId == "0" }) {
                    liveCats += CategoryEntity("live", "0", "Uncategorised", liveCats.size)
                }
                if (chans.isEmpty()) throw XtreamException("The provider returned no channels")

                val vodCats = ArrayList<CategoryEntity>()
                val movies = ArrayList<MovieEntity>()
                try {
                    status.value = "Loading movie categories…"
                    xtream.objects(a, "get_vod_categories") { m ->
                        val id = m["category_id"] ?: return@objects
                        vodCats += CategoryEntity("vod", id, m["category_name"]?.trim().orEmpty().ifEmpty { "Category $id" }, vodCats.size)
                    }
                    val vodNames = vodCats.associate { it.id to it.name }
                    status.value = "Loading movies…"
                    xtream.objects(a, "get_vod_streams") { m ->
                        val id = m.int("stream_id") ?: return@objects
                        val cat = m["category_id"] ?: "0"
                        val name = m["name"]?.trim().orEmpty().ifEmpty { "Movie $id" }
                        movies += MovieEntity(
                            streamId = id, name = name, categoryId = cat,
                            icon = m["stream_icon"]?.takeIf { it.startsWith("http") },
                            rating = m["rating"]?.takeIf { it.isNotBlank() && it != "0" },
                            ext = m["container_extension"]?.takeIf { it.isNotBlank() } ?: "mp4",
                            added = m["added"]?.toLongOrNull() ?: 0L,
                            english = Language.isEnglish(name, vodNames[cat]),
                            position = movies.size,
                        )
                    }
                } catch (e: Exception) {
                    Log.w("Tellybox", "Movies could not be loaded", e)
                }

                val seriesCats = ArrayList<CategoryEntity>()
                val series = ArrayList<SeriesEntity>()
                try {
                    status.value = "Loading series…"
                    xtream.objects(a, "get_series_categories") { m ->
                        val id = m["category_id"] ?: return@objects
                        seriesCats += CategoryEntity(CatType.SERIES, id, m["category_name"]?.trim().orEmpty().ifEmpty { "Category $id" }, seriesCats.size)
                    }
                    val names = seriesCats.associate { it.id to it.name }
                    xtream.objects(a, "get_series") { m ->
                        val id = m.int("series_id") ?: return@objects
                        val cat = m["category_id"] ?: "0"
                        val name = m["name"]?.trim().orEmpty().ifEmpty { "Series $id" }
                        series += SeriesEntity(
                            seriesId = id, name = name, categoryId = cat,
                            cover = m["cover"]?.takeIf { it.startsWith("http") },
                            plot = m["plot"]?.takeIf { it.isNotBlank() },
                            genre = m["genre"]?.takeIf { it.isNotBlank() },
                            rating = m["rating"]?.takeIf { it.isNotBlank() && it != "0" },
                            year = (m["releaseDate"] ?: m["release_date"] ?: m["year"])?.take(4)?.takeIf { it.isNotBlank() },
                            english = Language.isEnglish(name, names[cat]),
                            lastModified = m["last_modified"]?.toLongOrNull() ?: 0L,
                            position = series.size,
                        )
                    }
                } catch (e: Exception) {
                    Log.w("Tellybox", "Series could not be loaded", e)
                }

                status.value = "Saving playlist…"
                db.withTransaction {
                    val c = db.catalog()
                    c.clearCategories("live"); c.insertCategories(liveCats)
                    c.clearChannels(); c.insertChannels(chans)
                    c.clearCategories("vod"); c.insertCategories(vodCats)
                    c.clearMovies(); c.insertMovies(movies)
                    c.clearCategories(CatType.SERIES); c.insertCategories(seriesCats)
                    c.clearSeries(); c.insertSeries(series)
                }
                prefs.lastPlaylistRefresh = System.currentTimeMillis()
                catalogVersion.value++
                status.value = null
            } catch (e: Exception) {
                status.value = null
                throw e
            }
        }
    }

    suspend fun refreshEpg() = epgMutex.withLock {
        withContext(Dispatchers.IO) {
            val a = account ?: return@withContext
            try {
                val urls = listOf(xtream.xmltvUrl(a)) +
                    prefs.extraEpgUrls.split(Regex("[\\s,]+")).filter { it.startsWith("http", true) }
                val files = ArrayList<File>()
                urls.forEachIndexed { i, url ->
                    status.value = "Downloading TV guide ${i + 1}/${urls.size}…"
                    try {
                        val f = File(context.cacheDir, "epg_$i.xml")
                        download(url, f)
                        files += f
                    } catch (e: Exception) {
                        Log.w("Tellybox", "EPG download failed: $url", e)
                    }
                }
                if (files.isEmpty()) throw IOException("could not download the guide")

                val now = System.currentTimeMillis()
                val from = now - 12 * 3_600_000L
                val to = now + 4 * 86_400_000L
                val dao = db.epg()
                db.runInTransaction { dao.clearProgrammes(); dao.clearEpgChannels() }
                epgVersion.value++

                val progs = ArrayList<ProgrammeEntity>(5000)
                val chans = ArrayList<EpgChannelEntity>(1000)
                var count = 0
                fun flush() {
                    if (progs.isEmpty() && chans.isEmpty()) return
                    db.runInTransaction {
                        if (chans.isNotEmpty()) dao.insertEpgChannels(chans)
                        if (progs.isNotEmpty()) dao.insertProgrammes(progs)
                    }
                    progs.clear(); chans.clear()
                }
                status.value = "Processing TV guide…"
                for (f in files) {
                    try {
                        f.inputStream().use { input ->
                            Xmltv.parse(input, from, to,
                                onChannel = { chans += it; if (chans.size >= 1000) flush() },
                                onProgramme = {
                                    progs += it
                                    count++
                                    if (progs.size >= 5000) {
                                        flush()
                                        status.value = "Processing TV guide… $count programmes"
                                    }
                                })
                        }
                    } catch (e: Exception) {
                        Log.w("Tellybox", "EPG parse failed: ${f.name}", e)
                    } finally {
                        flush()
                        f.delete()
                    }
                }
                prefs.lastEpgRefresh = System.currentTimeMillis()
                epgVersion.value++
                status.value = null
            } catch (e: Exception) {
                status.value = null
                throw e
            }
        }
    }

    private fun download(url: String, dest: File) {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        epgHttp.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("empty response")
            dest.outputStream().use { out -> body.byteStream().copyTo(out, 1 shl 16) }
        }
    }

    // ---------------------------------------------------------------- movies

    suspend fun movies(englishOnly: Boolean, categoryId: String?, query: String) =
        withContext(Dispatchers.IO) { db.catalog().movies(englishOnly, categoryId, query.trim()) }

    suspend fun movieCategories(englishOnly: Boolean) =
        withContext(Dispatchers.IO) { db.catalog().movieCategories(englishOnly) }

    suspend fun movieInfo(id: Int): MovieInfo? = withContext(Dispatchers.IO) {
        val a = account ?: return@withContext null
        try { xtream.movieInfo(a, id) } catch (e: Exception) { Log.w("Tellybox", "vod info", e); null }
    }

    // ---------------------------------------------------------------- stream urls

    fun liveUrl(ch: Channel): String = xtream.liveUrl(account!!, ch.streamId, prefs.liveFormat)
    fun movieUrl(m: MovieEntity): String = xtream.movieUrl(account!!, m.streamId, m.ext)
    fun episodeUrl(e: Episode): String = xtream.episodeUrl(account!!, e.id, e.ext)

    /** Recordings always use MPEG-TS: it can simply be appended to a file. */
    fun recordingUrl(streamId: Int): String? = account?.let { xtream.liveUrl(it, streamId, "ts") }

    // ---------------------------------------------------------------- series

    suspend fun series(englishOnly: Boolean, categoryId: String?, query: String) =
        withContext(Dispatchers.IO) { db.catalog().series(englishOnly, categoryId, query.trim()) }

    suspend fun seriesCategories(englishOnly: Boolean) =
        withContext(Dispatchers.IO) { db.catalog().seriesCategories(englishOnly) }

    suspend fun seriesInfo(id: Int): SeriesDetails? = withContext(Dispatchers.IO) {
        val a = account ?: return@withContext null
        try { xtream.seriesInfo(a, id) } catch (e: Exception) { Log.w("Tellybox", "series info", e); null }
    }

    // ---------------------------------------------------------------- catch-up

    /** True when the provider keeps an archive of this channel that covers the programme. */
    fun canCatchUp(ch: Channel, p: Programme, now: Long = System.currentTimeMillis()): Boolean =
        ch.tvArchive && p.start < now && p.start >= now - ch.archiveDays.coerceAtLeast(1) * 86_400_000L

    fun catchupUrl(ch: Channel, p: Programme): String {
        val tz = prefs.serverTimezone.takeIf { it.isNotBlank() }?.let { TimeZone.getTimeZone(it) } ?: TimeZone.getDefault()
        val minutes = ((p.stop - p.start) / 60_000L).toInt().coerceAtLeast(1) + 1
        return xtream.catchupUrl(account!!, ch.streamId, p.start, minutes, tz)
    }

    // ---------------------------------------------------------------- recordings

    val recordings = db.recordings().all().stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun scheduleRecording(ch: Channel, title: String, start: Long, stop: Long): Long = withContext(Dispatchers.IO) {
        val rec = RecordingEntity(streamId = ch.streamId, channelName = ch.name, title = title,
            start = start, stop = stop, status = RecStatus.SCHEDULED)
        val id = db.recordings().insert(rec)
        RecordingScheduler.schedule(context, rec.copy(id = id))
        id
    }

    /** Stops a running recording or cancels a scheduled one. */
    suspend fun stopRecording(id: Long) = withContext(Dispatchers.IO) {
        val r = db.recordings().get(id) ?: return@withContext
        when (r.status) {
            RecStatus.SCHEDULED -> {
                RecordingScheduler.cancel(context, id)
                db.recordings().update(r.copy(status = RecStatus.CANCELLED))
            }
            RecStatus.RECORDING -> RecordingService.stop(context, id)
        }
    }

    suspend fun deleteRecording(id: Long) = withContext(Dispatchers.IO) {
        val r = db.recordings().get(id) ?: return@withContext
        if (r.status == RecStatus.RECORDING) {
            RecordingService.stop(context, id)
            delay(1_500)
        }
        RecordingScheduler.cancel(context, id)
        r.filePath?.let { File(it).delete() }
        db.recordings().delete(id)
        prefs.setResumePosition("rec_$id", 0)
    }

    /** After a reboot or app start: re-arm alarms and tidy up recordings that were interrupted. */
    suspend fun rescheduleRecordings() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        for (r in db.recordings().active()) {
            when {
                r.stop <= now && r.status == RecStatus.RECORDING ->
                    db.recordings().update(r.copy(status = if (r.bytes > 0) RecStatus.DONE else RecStatus.FAILED,
                        error = "Interrupted"))
                r.stop <= now -> db.recordings().update(r.copy(status = RecStatus.FAILED, error = "Missed: the device was off"))
                else -> RecordingScheduler.schedule(context, r)
            }
        }
    }

    // ---------------------------------------------------------------- backup

    /** Settings and playlist edits as JSON. The password is never included. */
    suspend fun exportBackup(): String = withContext(Dispatchers.IO) {
        val settings = JSONObject()
            .put("server", prefs.server).put("username", prefs.username)
            .put("liveFormat", prefs.liveFormat).put("extraEpgUrls", prefs.extraEpgUrls)
            .put("englishOnly", prefs.englishOnly).put("invertChannelKeys", prefs.invertChannelKeys)
            .put("pipEnabled", prefs.pipEnabled).put("pinHash", prefs.pinHash)
            .put("lockSettings", prefs.lockSettings).put("lockedCategories", JSONArray(prefs.lockedCategories.toList()))
        val channels = JSONArray()
        db.edits().allChannelEdits().forEach { e ->
            channels.put(JSONObject().put("streamId", e.streamId).put("customName", e.customName ?: JSONObject.NULL)
                .put("epgOverride", e.epgOverride ?: JSONObject.NULL).put("epgShiftMin", e.epgShiftMin)
                .put("hidden", e.hidden).put("favorite", e.favorite)
                .put("customCategoryId", e.customCategoryId ?: JSONObject.NULL).put("sortIndex", e.sortIndex ?: JSONObject.NULL))
        }
        val groups = JSONArray()
        db.edits().allGroupEdits().forEach { g ->
            groups.put(JSONObject().put("categoryId", g.categoryId).put("customName", g.customName ?: JSONObject.NULL)
                .put("hidden", g.hidden).put("sortIndex", g.sortIndex ?: JSONObject.NULL))
        }
        JSONObject().put("app", "tellybox").put("version", 1).put("created", System.currentTimeMillis())
            .put("settings", settings).put("channelEdits", channels).put("groupEdits", groups)
            .toString(2)
    }

    /** Restores a backup made by [exportBackup]. Returns a short summary. */
    suspend fun importBackup(text: String): String = withContext(Dispatchers.IO) {
        val root = try { JSONObject(text) } catch (e: Exception) { throw IOException("This is not a Tellybox backup file") }
        if (root.optString("app") != "tellybox") throw IOException("This is not a Tellybox backup file")
        fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k)
        fun JSONObject.intOrNull(k: String): Int? = if (isNull(k) || !has(k)) null else optInt(k)
        root.optJSONObject("settings")?.let { st ->
            if (!prefs.loggedIn) {
                st.str("server")?.let { prefs.server = it }
                st.str("username")?.let { prefs.username = it }
            }
            st.str("liveFormat")?.let { prefs.liveFormat = it }
            st.str("extraEpgUrls")?.let { prefs.extraEpgUrls = it }
            if (st.has("englishOnly")) prefs.englishOnly = st.optBoolean("englishOnly")
            if (st.has("invertChannelKeys")) prefs.invertChannelKeys = st.optBoolean("invertChannelKeys")
            if (st.has("pipEnabled")) prefs.pipEnabled = st.optBoolean("pipEnabled")
            st.str("pinHash")?.let { prefs.pinHash = it }
            if (st.has("lockSettings")) prefs.lockSettings = st.optBoolean("lockSettings")
            st.optJSONArray("lockedCategories")?.let { arr -> prefs.lockedCategories = (0 until arr.length()).map { arr.getString(it) }.toSet() }
            lock.value = LockState(prefs.lockedCategories, prefs.pinHash.isNotEmpty(), false, prefs.lockSettings)
        }
        val ch = root.optJSONArray("channelEdits") ?: JSONArray()
        val chEdits = (0 until ch.length()).map { i ->
            val o = ch.getJSONObject(i)
            ChannelEdit(o.getInt("streamId"), o.str("customName"), o.str("epgOverride"), o.optInt("epgShiftMin"),
                o.optBoolean("hidden"), o.optBoolean("favorite"), o.str("customCategoryId"), o.intOrNull("sortIndex"))
        }
        val gr = root.optJSONArray("groupEdits") ?: JSONArray()
        val grEdits = (0 until gr.length()).map { i ->
            val o = gr.getJSONObject(i)
            GroupEdit(o.getString("categoryId"), o.str("customName"), o.optBoolean("hidden"), o.intOrNull("sortIndex"))
        }
        db.edits().upsertChannelEdits(chEdits)
        db.edits().upsertGroupEdits(grEdits)
        "Restored ${chEdits.size} channel edits, ${grEdits.size} group edits and your settings"
    }

    suspend fun downloadText(url: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body?.string() ?: throw IOException("empty response")
        }
    }
}
