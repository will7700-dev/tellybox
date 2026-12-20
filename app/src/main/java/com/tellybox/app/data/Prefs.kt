package com.tellybox.app.data

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("tellybox", Context.MODE_PRIVATE)

    private fun str(key: String, def: String = "") = sp.getString(key, def) ?: def
    private fun putStr(key: String, value: String) = sp.edit().putString(key, value).apply()

    var server: String
        get() = str("server")
        set(v) = putStr("server", v)
    var username: String
        get() = str("username")
        set(v) = putStr("username", v)
    var password: String
        get() = str("password")
        set(v) = putStr("password", v)
    var expDate: String
        get() = str("exp_date")
        set(v) = putStr("exp_date", v)
    var maxConnections: String
        get() = str("max_connections")
        set(v) = putStr("max_connections", v)

    /** "ts" (MPEG-TS) or "m3u8" (HLS). */
    var liveFormat: String
        get() = str("live_format", "ts")
        set(v) = putStr("live_format", v)

    /** Extra XMLTV guide URLs, one per line. Merged with the provider's own guide. */
    var extraEpgUrls: String
        get() = str("extra_epg_urls")
        set(v) = putStr("extra_epg_urls", v)

    /** Movies: only show titles tagged EN. On by default. */
    var englishOnly: Boolean
        get() = sp.getBoolean("english_only", true)
        set(v) = sp.edit().putBoolean("english_only", v).apply()

    /** false: D-pad up = next channel number. true: D-pad up = previous channel number. */
    var invertChannelKeys: Boolean
        get() = sp.getBoolean("invert_channel_keys", false)
        set(v) = sp.edit().putBoolean("invert_channel_keys", v).apply()

    var lastPlaylistRefresh: Long
        get() = sp.getLong("last_playlist_refresh", 0)
        set(v) = sp.edit().putLong("last_playlist_refresh", v).apply()
    var lastEpgRefresh: Long
        get() = sp.getLong("last_epg_refresh", 0)
        set(v) = sp.edit().putLong("last_epg_refresh", v).apply()

    /** Time zone of the Xtream server (used for catch-up URLs). */
    var serverTimezone: String
        get() = str("server_timezone")
        set(v) = putStr("server_timezone", v)

    /** SHA-256 of the parental PIN, empty = no PIN. */
    var pinHash: String
        get() = str("pin_hash")
        set(v) = putStr("pin_hash", v)

    /** Locked categories as "live:ID", "vod:ID", "series:ID". */
    var lockedCategories: Set<String>
        get() = sp.getStringSet("locked_categories", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("locked_categories", v).apply()

    /** Ask for the PIN before opening Settings and the Playlist editor. */
    var lockSettings: Boolean
        get() = sp.getBoolean("lock_settings", false)
        set(v) = sp.edit().putBoolean("lock_settings", v).apply()

    var pipEnabled: Boolean
        get() = sp.getBoolean("pip_enabled", true)
        set(v) = sp.edit().putBoolean("pip_enabled", v).apply()

    /** Resume points. Movies use their stream id as key, episodes "ep_ID", recordings "rec_ID". */
    fun resumePosition(key: String): Long = sp.getLong("resume_$key", 0)
    fun setResumePosition(key: String, ms: Long) {
        if (ms <= 0) sp.edit().remove("resume_$key").apply()
        else sp.edit().putLong("resume_$key", ms).apply()
    }

    val loggedIn: Boolean get() = server.isNotBlank() && username.isNotBlank()

    fun clearAll() = sp.edit().clear().apply()
}
