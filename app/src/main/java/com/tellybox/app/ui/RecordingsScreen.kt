package com.tellybox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.tellybox.app.App
import com.tellybox.app.data.RecStatus
import com.tellybox.app.data.RecordingEntity
import com.tellybox.app.data.RecordingService
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordingsScreen(onPlay: (List<VodItem>, Int, Long) -> Unit) {
    val repo = App.repo
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recordings by repo.recordings.collectAsState()
    var selected by remember { mutableStateOf<RecordingEntity?>(null) }
    val dateFmt = remember { SimpleDateFormat("EEE d MMM  HH:mm", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dir = remember { RecordingService.recordingsDir(context) }
    val free = remember(recordings) { RecordingService.freeBytes(dir) }

    fun play(r: RecordingEntity) {
        val path = r.filePath ?: return
        onPlay(listOf(VodItem("${r.channelName}: ${r.title}", File(path).toURI().toString(), "rec_${r.id}",
            dateFmt.format(Date(r.start)))), 0, repo.prefs.resumePosition("rec_${r.id}"))
    }

    Column(Modifier.fillMaxSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            Text("Recordings", style = MaterialTheme.typography.headlineSmall)
            Text("${formatBytes(free)} free on this device", color = Dim, modifier = Modifier.padding(top = 6.dp))
        }
        Text("Record from the TV guide (select a programme) or while watching (☰ menu, or the record key). " +
            "A recording uses one of your account's connections.", color = Dim, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(bottom = 8.dp))
        if (recordings.isEmpty()) {
            EmptyMessage("No recordings yet.")
        } else {
            LazyColumn(Modifier.fillMaxWidth()) {
                items(recordings, key = { it.id }) { r ->
                    val status = when (r.status) {
                        RecStatus.SCHEDULED -> "Scheduled"
                        RecStatus.RECORDING -> "● Recording  ${formatBytes(r.bytes)}"
                        RecStatus.DONE -> formatBytes(r.bytes) + (r.error?.let { "  ·  $it" } ?: "")
                        RecStatus.FAILED -> "Failed" + (r.error?.let { ": $it" } ?: "")
                        else -> "Cancelled"
                    }
                    TvItem(
                        "${r.title}  ·  ${r.channelName}",
                        supporting = "${dateFmt.format(Date(r.start))} – ${timeFmt.format(Date(r.stop))}",
                        trailing = status,
                        dim = r.status == RecStatus.CANCELLED || r.status == RecStatus.FAILED,
                    ) { selected = r }
                }
            }
        }
    }

    selected?.let { r ->
        val actions = buildList<Pair<String, () -> Unit>> {
            if (r.status == RecStatus.DONE && r.filePath != null) add("Play" to { selected = null; play(r) })
            if (r.status == RecStatus.RECORDING) add("Stop recording" to { selected = null; scope.launch { repo.stopRecording(r.id) } })
            if (r.status == RecStatus.SCHEDULED) add("Cancel recording" to { selected = null; scope.launch { repo.stopRecording(r.id) } })
            add("Delete" to { selected = null; scope.launch { repo.deleteRecording(r.id) } })
        }
        ActionDialog(r.title, "${r.channelName}  ·  ${dateFmt.format(Date(r.start))}", actions) { selected = null }
    }
}
