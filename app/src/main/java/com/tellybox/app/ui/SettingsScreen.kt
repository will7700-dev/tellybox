package com.tellybox.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.tellybox.app.data.BackupFiles
import com.tellybox.app.data.CatType
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.tellybox.app.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(onLoggedOut: () -> Unit) {
    val repo = App.repo
    val prefs = repo.prefs
    val scope = rememberCoroutineScope()
    val status by repo.status.collectAsState()
    val epgVersion by repo.epgVersion.collectAsState()
    val catalogVersion by repo.catalogVersion.collectAsState()
    val channels by repo.channels.collectAsState()
    var liveFormat by remember { mutableStateOf(prefs.liveFormat) }
    var englishOnly by remember { mutableStateOf(prefs.englishOnly) }
    var invert by remember { mutableStateOf(prefs.invertChannelKeys) }
    var extraEpg by remember { mutableStateOf(prefs.extraEpgUrls) }
    var confirmLogout by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val lock by repo.lock.collectAsState()
    var pinDialog by remember { mutableStateOf(0) } // 0 none, 1 new pin, 2 confirm
    var newPin by remember { mutableStateOf("") }
    var pickLocks by remember { mutableStateOf(false) }
    var pip by remember { mutableStateOf(prefs.pipEnabled) }
    var message by remember { mutableStateOf<String?>(null) }
    var restoreUrl by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf<Pair<String, String>?>(null) }
    val needsLegacyStorage = Build.VERSION.SDK_INT in 23..28
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    fun ensureStoragePermission() {
        if (needsLegacyStorage && ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE))
        }
    }
    val dateFmt = remember { SimpleDateFormat("d MMM yyyy HH:mm", Locale.getDefault()) }
    fun date(t: Long) = if (t <= 0) "never" else dateFmt.format(Date(t))

    val stats by produceState("", epgVersion, catalogVersion) {
        value = withContext(Dispatchers.IO) {
            val db = repo.db
            "${db.epg().epgChannelCount()} guide channels, ${db.epg().programmeCount()} programmes  ·  " +
                "${db.catalog().movieCount()} movies (${db.catalog().englishMovieCount()} English), ${db.catalog().seriesCount()} series"
        }
    }
    val expiry = prefs.expDate.toLongOrNull()?.let { dateFmt.format(Date(it * 1000)) } ?: "unlimited"

    Column(Modifier.fillMaxSize().widthIn(max = 900.dp).verticalScroll(rememberScrollState())) {
        SectionTitle("Account")
        Text("${prefs.username} @ ${prefs.server}", color = Dim)
        Text("Expires: $expiry  ·  Connections: ${prefs.maxConnections.ifEmpty { "?" }}", color = Dim)
        Spacer(Modifier.height(16.dp))

        SectionTitle("Playlist & TV guide")
        status?.let { Text(it, color = Accent) }
        Text("${channels.size} channels  ·  $stats", color = Dim)
        TvItem("Refresh playlist now", supporting = "Last updated ${date(prefs.lastPlaylistRefresh)}") {
            repo.refreshInBackground(force = true, playlist = true, epg = false)
        }
        TvItem("Refresh TV guide now", supporting = "Last updated ${date(prefs.lastEpgRefresh)}") {
            repo.refreshInBackground(force = true, playlist = false, epg = true)
        }
        TvTextField(
            "Extra guide (XMLTV) URLs, separated by spaces. Merged with the provider's guide.",
            extraEpg,
            { extraEpg = it; prefs.extraEpgUrls = it },
            placeholder = "Optional, e.g. http://guide.example/epg.xml.gz",
            keyboardType = KeyboardType.Uri,
        )
        Spacer(Modifier.height(16.dp))

        SectionTitle("Playback")
        TvItem("Live stream format", supporting = "Switch if some channels do not play",
            trailing = if (liveFormat == "ts") "MPEG-TS" else "HLS") {
            liveFormat = if (liveFormat == "ts") "m3u8" else "ts"
            prefs.liveFormat = liveFormat
        }
        TvItem("Channel up/down", supporting = "What D-pad ▲ does while watching",
            trailing = if (invert) "▲ = previous number" else "▲ = next number") {
            invert = !invert
            prefs.invertChannelKeys = invert
        }
        Spacer(Modifier.height(16.dp))

        SectionTitle("Movies & series")
        TvItem("English only", supporting = "Only titles tagged EN, ENG or English (in the name or category) can be browsed and played",
            trailing = if (englishOnly) "ON" else "OFF") {
            englishOnly = !englishOnly
            prefs.englishOnly = englishOnly
        }
        Spacer(Modifier.height(16.dp))

        SectionTitle("Parental control")
        TvItem(if (lock.hasPin) "Change PIN" else "Set a PIN", supporting = "4 or more digits") { pinDialog = 1 }
        if (lock.hasPin) {
            TvItem("Locked categories", supporting = "Live groups, movie and series categories that need the PIN",
                trailing = "${prefs.lockedCategories.size} locked") { pickLocks = true }
            TvItem("Lock Settings and Playlist editor", trailing = if (lock.lockSettings) "ON" else "OFF") {
                repo.setLockSettings(!lock.lockSettings)
            }
            if (lock.unlocked) TvItem("Lock again now", supporting = "Locked content is open until you lock it or restart the app") {
                repo.relock()
            }
            TvItem("Remove PIN", supporting = "Turns all locks off") { repo.setPin(null) }
        }
        Spacer(Modifier.height(16.dp))

        if (com.tellybox.app.ui.PipController.supported(context)) {
            SectionTitle("Picture-in-picture")
            TvItem("Keep live TV in a small window when you press Home", trailing = if (pip) "ON" else "OFF") {
                pip = !pip
                prefs.pipEnabled = pip
            }
            Spacer(Modifier.height(16.dp))
        }

        SectionTitle("Backup & restore")
        Text("Saves your settings, favourites, playlist edits and guide fixes (not your password).", color = Dim)
        TvItem("Back up now", supporting = "Saved to the Download folder and the app's folder") {
            ensureStoragePermission()
            scope.launch {
                val places = BackupFiles.save(context, repo.exportBackup())
                message = if (places.isEmpty()) "Backup failed: could not write a file" else "Backup saved to:\n" + places.joinToString("\n")
            }
        }
        TvItem("Restore from this device", supporting = "Looks for ${BackupFiles.NAME} in Download") {
            ensureStoragePermission()
            val found = BackupFiles.load(context)
            if (found == null) message = "No backup found on this device. Use \"Restore from a web link\" instead."
            else confirmRestore = found
        }
        TvItem("Restore from a web link", supporting = "A direct link to a ${BackupFiles.NAME} file") { restoreUrl = true }
        Spacer(Modifier.height(16.dp))

        SectionTitle("Sign out")
        TvItem("Log out", supporting = "Removes the account, playlist and all playlist edits from this device") {
            confirmLogout = true
        }
        Spacer(Modifier.height(32.dp))
    }

    if (pinDialog == 1) {
        TextEntryDialog("New PIN", "", password = true, keyboardType = KeyboardType.NumberPassword,
            onDismiss = { pinDialog = 0 }) { pin ->
            if (pin.length < 4 || pin.any { !it.isDigit() }) { message = "The PIN must be at least 4 digits"; pinDialog = 0 }
            else { newPin = pin; pinDialog = 2 }
        }
    }
    if (pinDialog == 2) {
        TextEntryDialog("Enter the new PIN again", "", password = true, keyboardType = KeyboardType.NumberPassword,
            onDismiss = { pinDialog = 0 }) { pin ->
            pinDialog = 0
            if (pin == newPin) { repo.setPin(pin); message = "PIN saved. Choose what to lock under \"Locked categories\"." }
            else message = "The PINs did not match"
        }
    }
    if (pickLocks) LockPicker(onDismiss = { pickLocks = false })
    if (restoreUrl) {
        TextEntryDialog("Backup link", "http://", keyboardType = KeyboardType.Uri, onDismiss = { restoreUrl = false }) { url ->
            restoreUrl = false
            scope.launch {
                try { confirmRestore = repo.downloadText(url) to url }
                catch (e: Exception) { message = "Could not download the backup: ${e.message}" }
            }
        }
    }
    confirmRestore?.let { (text, from) ->
        ConfirmDialog("Restore backup?", "From $from\nYour current playlist edits will be merged with the backup.", "Restore",
            onDismiss = { confirmRestore = null }) {
            confirmRestore = null
            scope.launch {
                message = try { repo.importBackup(text) } catch (e: Exception) { e.message ?: "Restore failed" }
                liveFormat = prefs.liveFormat; englishOnly = prefs.englishOnly; invert = prefs.invertChannelKeys
                extraEpg = prefs.extraEpgUrls; pip = prefs.pipEnabled
            }
        }
    }
    message?.let { m -> ConfirmDialog("Tellybox", m, "OK", onDismiss = { message = null }) { message = null } }

    if (confirmLogout) {
        ConfirmDialog("Log out?", "Your playlist edits and favourites on this device will be deleted.", "Log out",
            onDismiss = { confirmLogout = false }) {
            confirmLogout = false
            scope.launch {
                repo.logout()
                onLoggedOut()
            }
        }
    }
}

/** Pick which categories need the PIN. */
@androidx.compose.runtime.Composable
private fun LockPicker(onDismiss: () -> Unit) {
    val repo = App.repo
    val lock by repo.lock.collectAsState()
    val all by produceState<List<Triple<String, String, String>>>(emptyList()) {
        value = withContext(Dispatchers.IO) {
            val c = repo.db.catalog()
            c.categoriesNow(CatType.LIVE).map { Triple(CatType.LIVE, it.id, "Live: ${it.name}") } +
                c.categoriesNow(CatType.VOD).map { Triple(CatType.VOD, it.id, "Movies: ${it.name}") } +
                c.categoriesNow(CatType.SERIES).map { Triple(CatType.SERIES, it.id, "Series: ${it.name}") }
        }
    }
    PickerDialog("Locked categories (OK to switch)", all,
        { (type, id, label) -> (if ("$type:$id" in lock.locked) "🔒 " else "    ") + label },
        onDismiss = onDismiss) { (type, id, _) ->
        repo.setCategoryLocked(type, id, "$type:$id" !in lock.locked)
    }
}
