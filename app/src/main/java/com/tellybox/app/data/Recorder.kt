package com.tellybox.app.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.StatFs
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.tellybox.app.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Alarms that start scheduled recordings, even when the app is closed. */
object RecordingScheduler {
    const val EXTRA_ID = "recording_id"

    private fun pending(context: Context, id: Long): PendingIntent {
        val i = Intent(context, RecordingReceiver::class.java).setAction(RecordingReceiver.ACTION_START).putExtra(EXTRA_ID, id)
        return PendingIntent.getBroadcast(context, id.toInt(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun schedule(context: Context, rec: RecordingEntity) {
        if (rec.start <= System.currentTimeMillis() + 5_000) {
            RecordingService.start(context, rec.id)
            return
        }
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(context, rec.id)
        val exactAllowed = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exactAllowed) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, rec.start, pi)
        else am.setWindow(AlarmManager.RTC_WAKEUP, rec.start - 60_000, 60_000, pi)
    }

    fun cancel(context: Context, id: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pending(context, id))
    }
}

class RecordingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_START -> {
                val id = intent.getLongExtra(RecordingScheduler.EXTRA_ID, -1)
                if (id >= 0) RecordingService.start(context, id)
            }
            Intent.ACTION_BOOT_COMPLETED, "android.intent.action.QUICKBOOT_POWERON" -> {
                val result = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try { App.repo.rescheduleRecordings() } finally { result.finish() }
                }
            }
        }
    }

    companion object { const val ACTION_START = "com.tellybox.app.RECORD_START" }
}

/** Foreground service that saves live MPEG-TS streams to files. */
class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Long, Job>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        val id = intent?.getLongExtra(RecordingScheduler.EXTRA_ID, -1) ?: -1
        when (intent?.action) {
            ACTION_STOP -> jobs[id]?.cancel()
            else -> if (id >= 0 && jobs[id]?.isActive != true) {
                jobs[id] = scope.launch { record(id) }.also { job ->
                    job.invokeOnCompletion { jobs.remove(id); stopIfIdle() }
                }
            }
        }
        stopIfIdle()
        return START_NOT_STICKY
    }

    private fun stopIfIdle() {
        if (jobs.isEmpty()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startInForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Recordings", NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Tellybox is recording")
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
    }

    private suspend fun record(id: Long) {
        val repo = App.repo
        val dao = repo.db.recordings()
        var rec = dao.get(id) ?: return
        if (rec.status != RecStatus.SCHEDULED && rec.status != RecStatus.RECORDING) return
        val now = System.currentTimeMillis()
        if (rec.stop <= now) {
            dao.update(rec.copy(status = RecStatus.FAILED, error = "Missed: the programme had already ended"))
            return
        }
        val url = repo.recordingUrl(rec.streamId)
        if (url == null) {
            dao.update(rec.copy(status = RecStatus.FAILED, error = "Not signed in"))
            return
        }
        val file = rec.filePath?.let { File(it) } ?: File(recordingsDir(this), fileName(rec))
        rec = rec.copy(status = RecStatus.RECORDING, filePath = file.absolutePath, error = null)
        dao.update(rec)

        val client = repo.http.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
        var bytes = file.length()
        var lastError: String? = null
        val buffer = ByteArray(1 shl 16)
        try {
            while (scope.isActive && System.currentTimeMillis() < rec.stop) {
                if (freeBytes(file.parentFile!!) < 300L * 1024 * 1024) { lastError = "Storage is full"; break }
                try {
                    val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw java.io.IOException("HTTP ${resp.code}")
                        val input = resp.body!!.byteStream()
                        FileOutputStream(file, true).use { out ->
                            var lastSave = 0L
                            while (scope.isActive && System.currentTimeMillis() < rec.stop) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                bytes += n
                                if (System.currentTimeMillis() - lastSave > 10_000) {
                                    lastSave = System.currentTimeMillis()
                                    dao.updateBytes(id, bytes)
                                }
                            }
                        }
                    }
                    lastError = null
                } catch (e: Exception) {
                    if (!scope.isActive) break
                    lastError = e.message ?: e.javaClass.simpleName
                    Log.w("Tellybox", "Recording $id interrupted, reconnecting", e)
                    delay(3_000)
                }
            }
        } finally {
            val stoppedEarly = System.currentTimeMillis() < rec.stop
            val status = when {
                bytes <= 0 -> RecStatus.FAILED
                else -> RecStatus.DONE
            }
            val note = when {
                bytes <= 0 -> lastError ?: "Nothing was received"
                stoppedEarly && lastError != null -> "Stopped early: $lastError"
                stoppedEarly -> "Stopped early"
                else -> null
            }
            runBlocking { dao.update(rec.copy(status = status, bytes = bytes, error = note)) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "recordings"
        private const val NOTIFICATION_ID = 4242
        const val ACTION_STOP = "com.tellybox.app.RECORD_STOP"

        fun start(context: Context, id: Long) {
            val i = Intent(context, RecordingService::class.java).putExtra(RecordingScheduler.EXTRA_ID, id)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context, id: Long) {
            val i = Intent(context, RecordingService::class.java).setAction(ACTION_STOP)
                .putExtra(RecordingScheduler.EXTRA_ID, id)
            ContextCompat.startForegroundService(context, i)
        }

        fun recordingsDir(context: Context): File =
            (context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(context.filesDir, "recordings"))
                .apply { mkdirs() }

        fun freeBytes(dir: File): Long = try { StatFs(dir.absolutePath).availableBytes } catch (e: Exception) { Long.MAX_VALUE }

        private fun fileName(rec: RecordingEntity): String {
            val date = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(rec.start))
            val safe = (rec.channelName + " " + rec.title).replace(Regex("[^A-Za-z0-9._ -]"), "").trim().take(60)
                .replace(' ', '_')
            return "${date}_${safe}_${rec.id}.ts"
        }
    }
}
