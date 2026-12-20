package com.tellybox.app

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone
import java.util.zip.GZIPOutputStream

/** A fake Xtream Codes panel with a small playlist, movies and a gzipped XMLTV guide. */
class FakeXtreamServer {
    val server = MockWebServer()
    val now = System.currentTimeMillis()

    private fun xmltvTime(t: Long, tz: String = "+0000"): String {
        val f = SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US)
        f.timeZone = TimeZone.getTimeZone("GMT$tz".replace("+0000", ""))
        return f.format(Date(t)) + " " + tz
    }

    private fun slot(i: Int): Long = now - (now % 1_800_000L) + i * 1_800_000L

    private fun xmltv(): ByteArray {
        val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8"?><tv generator-info-name="fake">""")
        sb.append("""<channel id="bbc1.uk"><display-name>BBC One</display-name><icon src="http://logo/bbc1.png"/></channel>""")
        sb.append("""<channel id="itv1.uk"><display-name>ITV 1</display-name></channel>""")
        sb.append("""<channel id="sky.sports.main"><display-name>Sky Sports Main Event</display-name></channel>""")
        val shows = mapOf(
            "bbc1.uk" to listOf("Breakfast", "Homes Under the Hammer", "Bargain Hunt", "BBC News at One", "Doctors", "Escape to the Country", "Pointless", "The One Show"),
            "itv1.uk" to listOf("Good Morning Britain", "Lorraine", "This Morning", "Loose Women", "ITV News", "Tipping Point", "The Chase", "Emmerdale"),
            "sky.sports.main" to listOf("Premier League Live", "Soccer AM", "Football Countdown", "Live: Arsenal v Spurs", "Gillette Soccer Special", "The Football Show", "Monday Night Football", "Sports News"),
        )
        for ((ch, titles) in shows) {
            titles.forEachIndexed { i, title ->
                val start = slot(i - 2)
                val stop = slot(i - 1)
                // One channel uses +0100 offsets to exercise time-zone handling.
                val tz = if (ch == "itv1.uk") "+0100" else "+0000"
                sb.append("""<programme start="${xmltvTime(start, tz)}" stop="${xmltvTime(stop, tz)}" channel="$ch">""")
                sb.append("""<title lang="en">$title</title><desc lang="en">About $title &amp; more.</desc></programme>""")
            }
        }
        sb.append("</tv>")
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(sb.toString().toByteArray()) }
        return bos.toByteArray()
    }

    private val movies = """[
        {"num":1,"name":"Die Hard","stream_id":501,"stream_icon":"","rating":"8.2","added":"1700000000","category_id":"10","container_extension":"mkv"},
        {"num":2,"name":"Amélie","stream_id":502,"stream_icon":null,"rating":"8.3","added":"1700000001","category_id":"11","container_extension":"mp4"},
        {"num":3,"name":"EN - Inception","stream_id":"503","rating":"8.8","added":"1700000002","category_id":"12","container_extension":"mp4"},
        {"num":4,"name":"|EN| Heat","stream_id":504,"rating":8.3,"added":"1700000003","category_id":"12","container_extension":"mp4"},
        {"num":5,"name":"Le Samouraï","stream_id":505,"added":"1700000004","category_id":"12","container_extension":"mp4"},
        {"num":6,"name":"THE END OF THE TOUR","stream_id":506,"added":"1700000005","category_id":"12","container_extension":"mp4"},
        {"num":7,"name":"Frozen 4K-EN","stream_id":507,"added":"1700000006","category_id":"12","container_extension":"mp4"},
        {"num":8,"name":"[EN] Gladiator","stream_id":508,"added":"1700000007","category_id":"12","container_extension":"mp4"},
        {"num":9,"name":"Heat ENG","stream_id":509,"added":"1700000008","category_id":"12","container_extension":"mp4"}
    ]"""

    private val liveStreams = """[
        {"num":1,"name":"UK: BBC One HD","stream_type":"live","stream_id":101,"stream_icon":"http://logo/bbc1.png","epg_channel_id":"BBC1.uk","category_id":"1","tv_archive":1,"tv_archive_duration":"7"},
        {"num":2,"name":"UK: ITV 1 HD","stream_type":"live","stream_id":"102","stream_icon":"","epg_channel_id":"wrong.id","category_id":"1","tv_archive":0},
        {"num":3,"name":"UK: Channel 4","stream_type":"live","stream_id":103,"epg_channel_id":null,"category_id":"1"},
        {"num":10,"name":"UK: Sky Sports Main Event","stream_type":"live","stream_id":110,"epg_channel_id":"sky.sports.main","category_id":"2"},
        {"num":11,"name":"UK: Sky Sports F1","stream_type":"live","stream_id":111,"epg_channel_id":"","category_id":"2"},
        {"num":99,"name":"Mystery channel","stream_type":"live","stream_id":199,"category_id":"77"}
    ]"""

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                fun json(s: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(s)
                return when (url.encodedPath) {
                    "/player_api.php" -> {
                        if (url.queryParameter("password") != "secret") return json("""{"user_info":{"auth":0}}""")
                        when (url.queryParameter("action")) {
                            null -> json("""{"user_info":{"username":"demo","auth":1,"status":"Active","exp_date":"1893456000","max_connections":"2"},"server_info":{"url":"x","timezone":"Europe/London"}}""")
                            "get_live_categories" -> json("""[{"category_id":"1","category_name":"UK | Entertainment","parent_id":0},{"category_id":"2","category_name":"UK | Sport","parent_id":0}]""")
                            "get_live_streams" -> json(liveStreams)
                            "get_vod_categories" -> json("""[{"category_id":"10","category_name":"EN | Action"},{"category_id":"11","category_name":"FR | Films"},{"category_id":"12","category_name":"Mixed"}]""")
                            "get_vod_streams" -> json(movies)
                            "get_series_categories" -> json("""[{"category_id":"20","category_name":"EN | Drama"},{"category_id":"21","category_name":"Séries FR"}]""")
                            "get_series" -> json("""[
                                {"num":1,"name":"Slow Horses","series_id":701,"cover":"http://img/sh.jpg","plot":"Spies.","genre":"Thriller","rating":"8.1","releaseDate":"2022-04-01","last_modified":"1700000100","category_id":"20"},
                                {"num":2,"name":"Lupin","series_id":702,"cover":"","category_id":"21","last_modified":"1700000200"},
                                {"num":3,"name":"ENG - The Office","series_id":703,"category_id":"21","last_modified":"1700000300"}
                            ]""")
                            "get_series_info" -> json("""{"seasons":[{"season_number":1},{"season_number":2}],
                                "info":{"name":"Slow Horses","plot":"Failed MI5 agents.","genre":"Thriller","rating":"8.1","cover":"http://img/sh.jpg"},
                                "episodes":{
                                  "2":[{"id":"9021","episode_num":"1","title":"Strange Games","container_extension":"mkv","season":2,"info":{"duration":"00:45:00"}}],
                                  "1":[{"id":"9012","episode_num":2,"title":"Work Drinks","container_extension":"mp4","season":1,"info":{"plot":"Drinks.","duration":"00:50:00"}},
                                       {"id":"9011","episode_num":1,"title":"Failure's Contagious","container_extension":"mp4","season":1,"info":{"plot":"Start."}}]
                                }}""")
                            "get_vod_info" -> json("""{"info":{"plot":"An NYPD officer tries to save his wife.","genre":"Action","releasedate":"1988-07-15","duration":"02:12:00","rating":"8.2","backdrop_path":["http://img/bd.jpg"]},"movie_data":{"stream_id":501}}""")
                            else -> json("[]")
                        }
                    }
                    "/xmltv.php" -> MockResponse().setBody(Buffer().write(xmltv()))
                    "/live/demo/secret/101.ts" -> MockResponse().setHeader("Content-Type", "video/mp2t")
                        .setBody(Buffer().write(ByteArray(188 * 500) { if (it % 188 == 0) 0x47 else 0 }))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    val baseUrl: String get() = server.url("/").toString().trimEnd('/')

    fun shutdown() = server.shutdown()
}
