package com.tellybox.app.data

import android.util.JsonReader
import android.util.JsonToken
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

const val USER_AGENT = "Tellybox/0.2 (Android TV)"

class XtreamException(message: String) : IOException(message)

data class Account(val server: String, val username: String, val password: String)

data class AuthInfo(val status: String, val expDate: String, val maxConnections: String, val timezone: String)

data class MovieInfo(
    val plot: String?, val genre: String?, val releaseDate: String?, val duration: String?,
    val rating: String?, val director: String?, val cast: String?, val poster: String?,
)

data class Episode(
    val id: String, val season: Int, val number: Int, val title: String, val ext: String,
    val plot: String?, val duration: String?, val image: String?,
)

data class SeriesDetails(
    val plot: String?, val genre: String?, val cast: String?, val releaseDate: String?, val rating: String?,
    val cover: String?, val seasons: List<Int>, val episodes: Map<Int, List<Episode>>,
)

private fun JSONObject.s(k: String): String? = optString(k).takeUnless { it.isBlank() || it == "null" }

typealias Row = Map<String, String?>

fun Row.int(key: String): Int? = this[key]?.toDoubleOrNull()?.toInt()

/** Minimal Xtream Codes "player_api" client. Big lists are streamed, never loaded whole. */
class XtreamClient(private val http: OkHttpClient) {

    fun normalizeServer(input: String): String {
        var s = input.trim().trimEnd('/')
        if (s.isEmpty()) throw XtreamException("Enter the server address")
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
        s = s.removeSuffix("/player_api.php").removeSuffix("/get.php").removeSuffix("/c").trimEnd('/')
        try { s.toHttpUrl() } catch (e: IllegalArgumentException) { throw XtreamException("Invalid server address") }
        return s
    }

    private fun api(a: Account, action: String?, extra: Map<String, String> = emptyMap()): HttpUrl {
        val b = "${a.server}/player_api.php".toHttpUrl().newBuilder()
            .addQueryParameter("username", a.username)
            .addQueryParameter("password", a.password)
        if (action != null) b.addQueryParameter("action", action)
        extra.forEach { (k, v) -> b.addQueryParameter(k, v) }
        return b.build()
    }

    private fun <T> get(url: HttpUrl, block: (ResponseBody) -> T): T {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw XtreamException("Server returned HTTP ${resp.code}")
            return block(resp.body ?: throw XtreamException("Empty response"))
        }
    }

    fun authenticate(a: Account): AuthInfo {
        val text = get(api(a, null)) { it.string() }
        val json = try { JSONObject(text) } catch (e: Exception) {
            throw XtreamException("The server did not answer like an Xtream Codes server")
        }
        val ui = json.optJSONObject("user_info") ?: throw XtreamException("Login failed: unexpected response")
        if (ui.optString("auth") != "1") throw XtreamException("Login failed: check the username and password")
        val status = ui.optString("status", "Active")
        if (!status.equals("Active", true)) throw XtreamException("Account status: $status")
        val tz = json.optJSONObject("server_info")?.optString("timezone")?.takeUnless { it.isBlank() || it == "null" }.orEmpty()
        return AuthInfo(status, ui.optString("exp_date").takeUnless { it == "null" }.orEmpty(),
            ui.optString("max_connections").takeUnless { it == "null" }.orEmpty(), tz)
    }

    /** Streams every object of a list action (get_live_streams, get_vod_streams …) to [onItem]. */
    fun objects(a: Account, action: String, onItem: (Row) -> Unit) {
        get(api(a, action)) { body ->
            JsonReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { r ->
                r.isLenient = true
                val first = try { r.peek() } catch (e: EOFException) { return@use }
                when (first) {
                    JsonToken.BEGIN_ARRAY -> {
                        r.beginArray()
                        while (r.hasNext()) {
                            if (r.peek() == JsonToken.BEGIN_OBJECT) onItem(readFlat(r)) else r.skipValue()
                        }
                        r.endArray()
                    }
                    JsonToken.BEGIN_OBJECT -> { // a few panels return {"id": {...}, ...}
                        r.beginObject()
                        while (r.hasNext()) {
                            r.nextName()
                            if (r.peek() == JsonToken.BEGIN_OBJECT) onItem(readFlat(r)) else r.skipValue()
                        }
                        r.endObject()
                    }
                    else -> r.skipValue()
                }
            }
        }
    }

    private fun readFlat(r: JsonReader): Row {
        val m = HashMap<String, String?>()
        r.beginObject()
        while (r.hasNext()) {
            val k = r.nextName()
            m[k] = when (r.peek()) {
                JsonToken.STRING, JsonToken.NUMBER -> r.nextString()
                JsonToken.BOOLEAN -> r.nextBoolean().toString()
                JsonToken.NULL -> { r.nextNull(); null }
                else -> { r.skipValue(); null }
            }
        }
        r.endObject()
        return m
    }

    fun movieInfo(a: Account, vodId: Int): MovieInfo {
        val text = get(api(a, "get_vod_info", mapOf("vod_id" to vodId.toString()))) { it.string() }
        val info = JSONObject(text).optJSONObject("info") ?: JSONObject()
        fun s(k: String) = info.optString(k).takeUnless { it.isBlank() || it == "null" }
        val backdrop = (info.opt("backdrop_path") as? JSONArray)?.optString(0)
        return MovieInfo(
            plot = s("plot") ?: s("description"),
            genre = s("genre"),
            releaseDate = s("releasedate") ?: s("release_date") ?: s("year"),
            duration = s("duration"),
            rating = s("rating"),
            director = s("director"),
            cast = s("cast") ?: s("actors"),
            poster = s("movie_image") ?: s("cover_big") ?: backdrop,
        )
    }

    fun seriesInfo(a: Account, seriesId: Int): SeriesDetails {
        val text = get(api(a, "get_series_info", mapOf("series_id" to seriesId.toString()))) { it.string() }
        val json = JSONObject(text)
        val info = json.optJSONObject("info") ?: JSONObject()
        val eps = sortedMapOf<Int, MutableList<Episode>>()
        fun add(o: JSONObject, seasonHint: Int) {
            val id = o.s("id") ?: return
            val season = o.s("season")?.toDoubleOrNull()?.toInt() ?: seasonHint
            val list = eps.getOrPut(season) { mutableListOf() }
            val inf = o.optJSONObject("info")
            list += Episode(
                id = id, season = season,
                number = o.s("episode_num")?.toDoubleOrNull()?.toInt() ?: (list.size + 1),
                title = o.s("title") ?: "Episode ${list.size + 1}",
                ext = o.s("container_extension") ?: "mp4",
                plot = inf?.s("plot"), duration = inf?.s("duration"), image = inf?.s("movie_image"),
            )
        }
        when (val e = json.opt("episodes")) {
            is JSONObject -> e.keys().forEach { k ->
                val arr = e.optJSONArray(k) ?: return@forEach
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(it, k.toIntOrNull() ?: 0) }
            }
            is JSONArray -> for (i in 0 until e.length()) {
                when (val item = e.opt(i)) {
                    is JSONArray -> for (j in 0 until item.length()) item.optJSONObject(j)?.let { add(it, i + 1) }
                    is JSONObject -> add(item, 0)
                }
            }
        }
        val backdrop = (info.opt("backdrop_path") as? JSONArray)?.optString(0)
        return SeriesDetails(
            plot = info.s("plot"), genre = info.s("genre"), cast = info.s("cast"),
            releaseDate = info.s("releaseDate") ?: info.s("release_date"), rating = info.s("rating"),
            cover = info.s("cover") ?: backdrop,
            seasons = eps.keys.toList(),
            episodes = eps.mapValues { (_, v) -> v.sortedBy { it.number } },
        )
    }

    fun xmltvUrl(a: Account): String = "${a.server}/xmltv.php".toHttpUrl().newBuilder()
        .addQueryParameter("username", a.username).addQueryParameter("password", a.password)
        .build().toString()

    private fun streamUrl(a: Account, kind: String, file: String): String =
        a.server.toHttpUrl().newBuilder()
            .addPathSegment(kind).addPathSegment(a.username).addPathSegment(a.password).addPathSegment(file)
            .build().toString()

    fun liveUrl(a: Account, streamId: Int, ext: String) = streamUrl(a, "live", "$streamId.$ext")
    fun movieUrl(a: Account, streamId: Int, ext: String) = streamUrl(a, "movie", "$streamId.$ext")
    fun episodeUrl(a: Account, episodeId: String, ext: String) = streamUrl(a, "series", "$episodeId.$ext")

    /** Catch-up: /timeshift/user/pass/MINUTES/YYYY-MM-DD:HH-MM/ID.ts with the start in the server's time zone. */
    fun catchupUrl(a: Account, streamId: Int, start: Long, durationMin: Int, tz: TimeZone): String {
        val f = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US).apply { timeZone = tz }
        return a.server.toHttpUrl().newBuilder()
            .addPathSegment("timeshift").addPathSegment(a.username).addPathSegment(a.password)
            .addPathSegment(durationMin.toString()).addPathSegment(f.format(Date(start)))
            .addPathSegment("$streamId.ts")
            .build().toString()
    }
}
