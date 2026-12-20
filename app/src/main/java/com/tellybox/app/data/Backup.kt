package com.tellybox.app.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File

/** Where backups are written and read on the device. */
object BackupFiles {
    const val NAME = "tellybox-backup.json"

    private fun appFile(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, NAME)

    @Suppress("DEPRECATION")
    private fun legacyDownloads() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), NAME)

    /** Writes the backup; returns the places it was saved to. */
    fun save(context: Context, text: String): List<String> {
        val saved = ArrayList<String>()
        try {
            appFile(context).writeText(text)
            saved += appFile(context).absolutePath
        } catch (e: Exception) { Log.w("Tellybox", "backup app dir", e) }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val existing = resolver.query(collection, arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(NAME), null)?.use { c ->
                    if (c.moveToFirst()) android.content.ContentUris.withAppendedId(collection, c.getLong(0)) else null
                }
                val uri = existing ?: resolver.insert(collection, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, NAME)
                    put(MediaStore.Downloads.MIME_TYPE, "application/json")
                })
                if (uri != null) {
                    resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
                    saved += "Download/$NAME"
                }
            } else {
                val f = legacyDownloads()
                f.parentFile?.mkdirs()
                f.writeText(text)
                saved += f.absolutePath
            }
        } catch (e: Exception) { Log.w("Tellybox", "backup downloads", e) }
        return saved
    }

    /** Finds a backup on the device: Downloads first, then the app's own folder. */
    fun load(context: Context): Pair<String, String>? {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                resolver.query(collection, arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(NAME), null)?.use { c ->
                    if (c.moveToFirst()) {
                        val uri = android.content.ContentUris.withAppendedId(collection, c.getLong(0))
                        resolver.openInputStream(uri)?.use { return it.readBytes().decodeToString() to "Download/$NAME" }
                    }
                }
            }
        } catch (e: Exception) { Log.w("Tellybox", "restore mediastore", e) }
        try {
            val f = legacyDownloads()
            if (f.canRead()) return f.readText() to f.absolutePath
        } catch (e: Exception) { Log.w("Tellybox", "restore legacy", e) }
        val a = appFile(context)
        if (a.canRead()) return a.readText() to a.absolutePath
        return null
    }
}
