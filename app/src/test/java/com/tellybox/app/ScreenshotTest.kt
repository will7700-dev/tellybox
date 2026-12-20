package com.tellybox.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tellybox.app.ui.AppTheme
import com.tellybox.app.ui.HomeScreen
import com.tellybox.app.ui.LoginScreen
import com.tellybox.app.ui.Tab
import com.tellybox.app.ui.UiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders each screen at 1920x1080 (Fire TV) and saves PNGs to app/build/screenshots. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var fake: FakeXtreamServer
    private val outDir = File("build/screenshots").apply { mkdirs() }

    @Before fun setUp() { fake = FakeXtreamServer() }
    @After fun tearDown() { fake.shutdown() }

    private fun save(name: String) {
        compose.waitForIdle()
        Thread.sleep(300)
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun login() {
        compose.setContent { AppTheme { LoginScreen(onLoggedIn = {}) } }
        save("01-login")
    }

    @Test fun homeTabs() {
        val repo = App.repo
        runBlocking {
            repo.login(fake.baseUrl, "demo", "secret")
            repo.refreshPlaylist()
            repo.refreshEpg()
            repo.editChannel(103) { it.copy(favorite = true) }
            repo.editChannel(102) { it.copy(epgOverride = "itv1.uk") }
            val now = System.currentTimeMillis()
            val itv = repo.channels.first { it.size == 6 }.first { it.streamId == 101 }
            repo.db.recordings().insert(com.tellybox.app.data.RecordingEntity(streamId = 101, channelName = itv.name,
                title = "Bargain Hunt", start = now - 7_200_000, stop = now - 3_600_000, status = "DONE", filePath = "/x.ts", bytes = 734_003_200))
            repo.db.recordings().insert(com.tellybox.app.data.RecordingEntity(streamId = 110, channelName = "UK: Sky Sports Main Event",
                title = "Live: Arsenal v Spurs", start = now + 3_600_000, stop = now + 9_000_000, status = "SCHEDULED"))
            withTimeout(5_000) { repo.channels.first { l -> l.size == 6 && l.any { it.favorite } } }
        }
        val ui = UiState().apply { liveGroup = "1"; guideGroup = "1"; movieCategory = null }
        compose.setContent { AppTheme { HomeScreen(ui, onPlayLive = { _, _ -> }, onPlayVod = { _, _, _ -> }, onLoggedOut = {}) } }
        save("02-live-tv")
        ui.tab = Tab.GUIDE; save("03-tv-guide")
        ui.tab = Tab.MOVIES; save("04-movies-english-only")
        ui.tab = Tab.SERIES; save("05-tv-series")
        ui.openSeries = runBlocking { repo.series(true, null, "") }.first { it.seriesId == 701 }
        Thread.sleep(500); save("06-series-episodes")
        ui.openSeries = null
        ui.tab = Tab.RECORDINGS; save("07-recordings")
        ui.tab = Tab.EDITOR; ui.editorGroup = "1"; save("08-playlist-editor")
        ui.tab = Tab.SETTINGS; save("09-settings")
    }
}
