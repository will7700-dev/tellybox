package com.tellybox.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tellybox.app.data.GroupIds
import com.tellybox.app.data.Language
import com.tellybox.app.data.Xmltv
import com.tellybox.app.data.XtreamException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoryTest {
    private lateinit var fake: FakeXtreamServer
    private val repo get() = App.repo

    @Before fun setUp() { fake = FakeXtreamServer() }
    @After fun tearDown() { fake.shutdown() }

    private suspend fun loadAll() {
        repo.login(fake.baseUrl, "demo", "secret")
        repo.refreshPlaylist()
        repo.refreshEpg()
        withTimeout(5_000) { repo.channels.first { it.size == 6 } }
        withTimeout(5_000) { repo.groups.first { it.isNotEmpty() } }
    }

    @Test fun wrongPasswordIsRejected() = runBlocking {
        try {
            repo.login(fake.baseUrl, "demo", "nope")
            fail("expected failure")
        } catch (e: XtreamException) {
            assertTrue(e.message!!.contains("username and password"))
        }
        assertFalse(repo.prefs.loggedIn)
    }

    @Test fun serverAddressIsNormalised() {
        val x = repo.xtream
        assertEquals("http://host:8080", x.normalizeServer(" host:8080/ "))
        assertEquals("https://host", x.normalizeServer("https://host/player_api.php"))
    }

    @Test fun loadsPlaylistGroupsAndUrls() = runBlocking {
        loadAll()
        val groups = repo.groups.value
        assertEquals(listOf("UK | Entertainment", "UK | Sport", "Uncategorised"), groups.map { it.name })
        val chans = repo.channels.value
        val bbc = chans.first { it.streamId == 101 }
        assertEquals("UK: BBC One HD", bbc.name)
        assertTrue(bbc.tvArchive)
        assertEquals("0", chans.first { it.streamId == 199 }.groupId) // unknown category -> Uncategorised
        assertNull(chans.first { it.streamId == 111 }.epgId) // blank epg id
        assertEquals("${fake.baseUrl}/live/demo/secret/101.ts", repo.liveUrl(bbc))
        repo.prefs.liveFormat = "m3u8"
        assertEquals("${fake.baseUrl}/live/demo/secret/101.m3u8", repo.liveUrl(bbc))
        val visible = repo.visibleGroups(groups, chans).map { it.id }
        assertEquals(listOf(GroupIds.ALL, "1", "2", "0"), visible)
        assertEquals(listOf(101, 102, 103), repo.channelsIn("1", chans, groups).map { it.streamId })
    }

    @Test fun guideLoadsWithCaseInsensitiveIdsAndTimeZones() = runBlocking {
        loadAll()
        val now = System.currentTimeMillis()
        val bbc = repo.channels.value.first { it.streamId == 101 } // epg id "BBC1.uk" vs guide "bbc1.uk"
        val (cur, next) = repo.nowNext(bbc, now)
        assertEquals("Bargain Hunt", cur?.title)
        assertEquals("BBC News at One", next?.title)
        // ITV's guide uses +0100 offsets: must still line up with real time.
        val (itvNow, _) = repo.nowNext("itv1.uk", 0, now)
        assertEquals("This Morning", itvNow?.title)
        assertEquals(3, repo.searchEpgChannels("").size)
        assertEquals("Sky Sports Main Event", repo.searchEpgChannels("sky").single().name)
    }

    @Test fun editorFixesTheGuideAndPlaylist() = runBlocking {
        loadAll()
        val now = System.currentTimeMillis()
        // ITV has a wrong EPG id from the provider: no guide.
        assertNull(repo.nowNext(repo.channels.value.first { it.streamId == 102 }, now).first)

        // Link it to the right guide channel.
        repo.editChannel(102) { it.copy(epgOverride = "itv1.uk") }
        var itv = withTimeout(5_000) { repo.channels.first { l -> l.first { it.streamId == 102 }.epgOverridden } }.first { it.streamId == 102 }
        assertEquals("itv1.uk", itv.epgId)
        assertEquals("wrong.id", itv.providerEpgId)
        assertEquals("This Morning", repo.nowNext(itv, now).first?.title)

        // Shift the guide by +30 minutes: the previous programme is now "on".
        repo.editChannel(102) { it.copy(epgShiftMin = 30) }
        itv = withTimeout(5_000) { repo.channels.first { l -> l.first { it.streamId == 102 }.epgShiftMin == 30 } }.first { it.streamId == 102 }
        assertEquals("Lorraine", repo.nowNext(itv, now).first?.title)

        // "No guide".
        repo.editChannel(101) { it.copy(epgOverride = "") }
        val bbc = withTimeout(5_000) { repo.channels.first { l -> l.first { it.streamId == 101 }.epgId == null } }.first { it.streamId == 101 }
        assertNull(repo.nowNext(bbc, now).first)

        // Rename, favourite, hide, move between groups, reorder.
        repo.editChannel(103) { it.copy(customName = "Channel 4 HD", favorite = true) }
        repo.editChannel(110) { it.copy(hidden = true) }
        repo.editChannel(111) { it.copy(customCategoryId = "1") }
        withTimeout(5_000) { repo.channels.first { l -> l.first { it.streamId == 111 }.groupId == "1" } }
        repo.moveChannel(111, -1)
        val chans = withTimeout(5_000) { repo.channels.first { l -> l.first { it.streamId == 111 }.sort == 2 } }
        val groups = repo.groups.value
        assertEquals(listOf(101, 102, 111, 103), repo.channelsIn("1", chans, groups).map { it.streamId })
        assertEquals("Channel 4 HD", chans.first { it.streamId == 103 }.name)
        assertEquals(listOf(103), repo.channelsIn(GroupIds.FAVORITES, chans, groups).map { it.streamId })
        assertFalse(repo.channelsIn(GroupIds.ALL, chans, groups).any { it.streamId == 110 })
        assertTrue(repo.channelsIn("2", chans, groups, includeHidden = true).any { it.streamId == 110 })

        // Groups: rename, hide, reorder.
        repo.editGroup("2") { it.copy(customName = "Sport") }
        repo.moveGroup("2", -1)
        val g2 = withTimeout(5_000) { repo.groups.first { l -> l.firstOrNull()?.id == "2" } }
        assertEquals("Sport", g2.first().name)
        repo.editGroup("1") { it.copy(hidden = true) }
        val g3 = withTimeout(5_000) { repo.groups.first { l -> l.first { it.id == "1" }.hidden } }
        assertFalse(repo.visibleGroups(g3, chans).any { it.id == "1" })

        // Edits survive a playlist refresh.
        repo.refreshPlaylist()
        val after = withTimeout(5_000) { repo.channels.first { it.size == 6 } }
        assertEquals("Channel 4 HD", after.first { it.streamId == 103 }.name)
        assertEquals("itv1.uk", after.first { it.streamId == 102 }.epgId)
    }

    @Test fun englishOnlyMovieFilter() = runBlocking {
        loadAll()
        val en = repo.movies(englishOnly = true, categoryId = null, query = "").map { Language.cleanTitle(it.name) }.toSet()
        assertEquals(setOf("Die Hard", "Inception", "Heat", "Frozen 4K-EN", "Gladiator", "Heat ENG"), en)
        assertEquals(9, repo.movies(englishOnly = false, categoryId = null, query = "").size)

        val cats = repo.movieCategories(englishOnly = true)
        assertEquals(listOf("EN | Action" to 1, "Mixed" to 5), cats.map { it.name to it.cnt })
        assertEquals(3, repo.movieCategories(englishOnly = false).size)

        assertEquals(setOf("|EN| Heat", "Heat ENG"), repo.movies(true, null, "heat").map { it.name }.toSet())

        val info = repo.movieInfo(501)
        assertNotNull(info)
        assertEquals("Action", info!!.genre)
        assertEquals("http://img/bd.jpg", info.poster)
        val dieHard = repo.movies(true, "10", "").single()
        assertEquals("${fake.baseUrl}/movie/demo/secret/501.mkv", repo.movieUrl(dieHard))
    }

    @Test fun xmltvTimeParsing() {
        assertEquals(1734696000000L, Xmltv.parseTime("20241220120000 +0000"))
        assertEquals(1734692400000L, Xmltv.parseTime("20241220120000 +0100"))
        assertEquals(1734699600000L, Xmltv.parseTime("20241220120000 -0100"))
        assertEquals(1734696000000L, Xmltv.parseTime("20241220120000"))
        assertNull(Xmltv.parseTime("garbage"))
    }
}
