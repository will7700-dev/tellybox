package com.tellybox.app

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tellybox.app.data.AppDb
import com.tellybox.app.data.CatType
import com.tellybox.app.data.GroupIds
import com.tellybox.app.data.Language
import com.tellybox.app.data.Programme
import com.tellybox.app.data.RecStatus
import com.tellybox.app.data.RecordingEntity
import com.tellybox.app.data.RecordingScheduler
import com.tellybox.app.data.RecordingService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.Calendar
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
class FeaturesTest {
    private lateinit var fake: FakeXtreamServer
    private val repo get() = App.repo

    @get:Rule
    val migrationHelper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDb::class.java)

    @Before fun setUp() { fake = FakeXtreamServer() }
    @After fun tearDown() { fake.shutdown() }

    private suspend fun loadAll() {
        repo.login(fake.baseUrl, "demo", "secret")
        repo.refreshPlaylist()
        repo.refreshEpg()
        withTimeout(5_000) { repo.channels.first { it.size == 6 } }
        withTimeout(5_000) { repo.groups.first { it.isNotEmpty() } }
    }

    @Test fun seriesBrowseAndEpisodes() = runBlocking {
        loadAll()
        val en = repo.series(englishOnly = true, categoryId = null, query = "")
        assertEquals(setOf("Slow Horses", "ENG - The Office"), en.map { it.name }.toSet())
        assertEquals("The Office", Language.cleanTitle("ENG - The Office"))
        assertEquals(3, repo.series(false, null, "").size)
        assertEquals(listOf("EN | Drama" to 1, "Séries FR" to 1), repo.seriesCategories(true).map { it.name to it.cnt })

        val d = repo.seriesInfo(701)!!
        assertEquals(listOf(1, 2), d.seasons)
        assertEquals(listOf("Failure's Contagious", "Work Drinks"), d.episodes[1]!!.map { it.title })
        assertEquals("Failed MI5 agents.", d.plot)
        val ep = d.episodes[2]!!.single()
        assertEquals("${fake.baseUrl}/series/demo/secret/9021.mkv", repo.episodeUrl(ep))
    }

    @Test fun catchUpUrlUsesServerTimeZone() = runBlocking {
        loadAll()
        assertEquals("Europe/London", repo.prefs.serverTimezone)
        val bbc = repo.channels.value.first { it.streamId == 101 }
        // 1 July 2024 18:00 UTC = 19:00 in London (summer time). 45 min programme -> 46 min requested.
        val start = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(2024, 6, 1, 18, 0) }.timeInMillis
        val url = repo.catchupUrl(bbc, Programme("News", null, start, start + 45 * 60_000))
        assertEquals("${fake.baseUrl}/timeshift/demo/secret/46/2024-07-01:19-00/101.ts", url)

        val now = System.currentTimeMillis()
        val past = Programme("Old", null, now - 3_600_000, now - 1_800_000)
        assertTrue(repo.canCatchUp(bbc, past, now))
        assertFalse(repo.canCatchUp(bbc, Programme("Future", null, now + 60_000, now + 120_000), now))
        assertFalse(repo.canCatchUp(bbc, Programme("Too old", null, now - 8 * 86_400_000L, now - 8 * 86_400_000L + 1), now))
        val itv = repo.channels.value.first { it.streamId == 102 } // no archive
        assertFalse(repo.canCatchUp(itv, past, now))
    }

    @Test fun parentalLocks() = runBlocking {
        loadAll()
        val groups = repo.groups.value
        val chans = repo.channels.value
        repo.setCategoryLocked(CatType.LIVE, "2", true)
        // No PIN yet: locks have no effect.
        assertEquals(2, repo.channelsIn("2", chans, groups).size)

        repo.setPin("1234")
        assertTrue(repo.lock.value.isLocked(CatType.LIVE, "2"))
        assertTrue(repo.channelsIn("2", chans, groups).isEmpty())
        assertFalse(repo.channelsIn(GroupIds.ALL, chans, groups).any { it.groupId == "2" })
        assertTrue(repo.visibleGroups(groups, chans).first { it.id == "2" }.locked)

        assertFalse(repo.unlock("0000"))
        assertTrue(repo.unlock("1234"))
        assertEquals(2, repo.channelsIn("2", chans, groups).size)
        repo.relock()
        assertTrue(repo.channelsIn("2", chans, groups).isEmpty())

        repo.setLockSettings(true)
        assertTrue(repo.lock.value.settingsLocked)
        repo.setPin(null)
        assertFalse(repo.lock.value.settingsLocked)
        assertEquals(2, repo.channelsIn("2", chans, groups).size)
    }

    @Test fun backupRoundTrip() = runBlocking {
        loadAll()
        repo.editChannel(102) { it.copy(epgOverride = "itv1.uk", epgShiftMin = 30, customName = "ITV") }
        repo.editGroup("2") { it.copy(customName = "Sport") }
        repo.prefs.englishOnly = false
        val json = repo.exportBackup()
        assertFalse("password must not be in the backup", json.contains("secret"))

        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val places = com.tellybox.app.data.BackupFiles.save(ctx, json)
        assertTrue(places.isNotEmpty())
        val loaded = com.tellybox.app.data.BackupFiles.load(ctx)
        assertNotNull(loaded)

        // Wipe the edits, then restore.
        repo.editChannel(102) { com.tellybox.app.data.ChannelEdit(102) }
        repo.editGroup("2") { it.copy(customName = null) }
        repo.prefs.englishOnly = true
        val summary = repo.importBackup(loaded!!.first)
        assertTrue(summary, summary.startsWith("Restored 1 channel edits, 1 group edits"))
        val itv = withTimeout(5_000) { repo.channels.first { l -> l.first { it.streamId == 102 }.name == "ITV" } }.first { it.streamId == 102 }
        assertEquals("itv1.uk", itv.epgId)
        assertEquals(30, itv.epgShiftMin)
        assertEquals("Sport", withTimeout(5_000) { repo.groups.first { l -> l.first { it.id == "2" }.name == "Sport" } }.first { it.id == "2" }.name)
        assertFalse(repo.prefs.englishOnly)

        try { repo.importBackup("{\"hello\":1}"); throw AssertionError("should fail") } catch (e: java.io.IOException) { }
    }

    @Test fun recordingSavesTheStream() {
        runBlocking { loadAll() }
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val bbc = repo.channels.value.first { it.streamId == 101 }
        val now = System.currentTimeMillis()
        val id = runBlocking {
            repo.db.recordings().insert(RecordingEntity(streamId = 101, channelName = bbc.name, title = "Bargain Hunt",
                start = now, stop = now + 2_500, status = RecStatus.SCHEDULED))
        }
        // Robolectric reports 0 bytes free by default; pretend there are ~4 GB free.
        org.robolectric.shadows.ShadowStatFs.registerStats(RecordingService.recordingsDir(ctx), 2_000_000, 1_000_000, 1_000_000)
        val intent = android.content.Intent(ctx, RecordingService::class.java).putExtra(RecordingScheduler.EXTRA_ID, id)
        val controller = Robolectric.buildService(RecordingService::class.java, intent).create()
        controller.startCommand(0, 1)
        val rec = runBlocking {
            withTimeout(15_000) {
                while (true) {
                    ShadowLooper.idleMainLooper()
                    val r = repo.db.recordings().get(id)!!
                    if (r.status == RecStatus.DONE || r.status == RecStatus.FAILED) return@withTimeout r
                    delay(200)
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        }!!
        assertEquals("error=${rec.error}", RecStatus.DONE, rec.status)
        assertTrue("bytes=${rec.bytes}", rec.bytes >= 188 * 500)
        val f = File(rec.filePath!!)
        assertTrue(f.exists())
        assertEquals(0x47, f.readBytes()[0].toInt())

        // Scheduling in the future sets an alarm instead of recording now.
        val later = runBlocking { repo.scheduleRecording(bbc, "Later", now + 3_600_000, now + 7_200_000) }
        val am = ctx.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
        // Exact alarm where allowed, otherwise a window that opens up to a minute early.
        val trigger = shadowOf(am).nextScheduledAlarm!!.triggerAtTime
        assertTrue("trigger=$trigger", trigger in (now + 3_600_000 - 60_000)..(now + 3_600_000))
        runBlocking { repo.stopRecording(later) }
        assertEquals(RecStatus.CANCELLED, runBlocking { repo.db.recordings().get(later)!!.status })
        controller.destroy()
    }

    @Test fun databaseUpgradeFromFirstVersionKeepsEdits() {
        val name = "migration-test.db"
        migrationHelper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO channel_edit (streamId, customName, epgOverride, epgShiftMin, hidden, favorite, customCategoryId, sortIndex) VALUES (101, 'My BBC', 'bbc1.uk', 60, 0, 1, NULL, NULL)")
            close()
        }
        migrationHelper.runMigrationsAndValidate(name, 2, true)
        val db = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java, name).build()
        runBlocking {
            val e = db.edits().channelEdit(101)!!
            assertEquals("My BBC", e.customName)
            assertEquals(60, e.epgShiftMin)
            assertTrue(e.favorite)
            assertEquals(0, db.catalog().seriesCount())
        }
        db.close()
    }
}
