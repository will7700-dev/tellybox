package com.tellybox.app.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** Streaming XMLTV parser (plain or gzipped). Only programmes overlapping [from, to) are emitted. */
object Xmltv {

    fun parse(
        input: InputStream,
        from: Long,
        to: Long,
        onChannel: (EpgChannelEntity) -> Unit,
        onProgramme: (ProgrammeEntity) -> Unit,
    ) {
        val buffered = BufferedInputStream(input, 1 shl 16)
        buffered.mark(4)
        val b1 = buffered.read()
        val b2 = buffered.read()
        buffered.reset()
        val stream: InputStream = if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(buffered, 1 shl 16) else buffered

        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(stream, null)
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "channel" -> readChannel(p)?.let(onChannel)
                    "programme" -> readProgramme(p, from, to)?.let(onProgramme)
                }
            }
            ev = p.next()
        }
    }

    private fun readChannel(p: XmlPullParser): EpgChannelEntity? {
        val id = p.getAttributeValue(null, "id")?.trim()
        val depth = p.depth
        var name: String? = null
        var icon: String? = null
        while (true) {
            val e = p.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && p.depth == depth)) break
            if (e == XmlPullParser.START_TAG) when (p.name) {
                "display-name" -> { val t = p.nextText().trim(); if (name == null && t.isNotEmpty()) name = t }
                "icon" -> if (icon == null) icon = p.getAttributeValue(null, "src")
            }
        }
        if (id.isNullOrEmpty()) return null
        return EpgChannelEntity(id, name ?: id, icon)
    }

    private fun readProgramme(p: XmlPullParser, from: Long, to: Long): ProgrammeEntity? {
        val channel = p.getAttributeValue(null, "channel")?.trim()
        val start = parseTime(p.getAttributeValue(null, "start"))
        val stop = parseTime(p.getAttributeValue(null, "stop"))
        val wanted = channel != null && start != null && stop != null && stop > from && start < to && stop > start
        val depth = p.depth
        var title: String? = null
        var desc: String? = null
        while (true) {
            val e = p.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && p.depth == depth)) break
            if (wanted && e == XmlPullParser.START_TAG) when (p.name) {
                "title" -> { val t = p.nextText().trim(); if (title == null && t.isNotEmpty()) title = t }
                "desc" -> { val t = p.nextText().trim(); if (desc == null && t.isNotEmpty()) desc = t }
            }
        }
        if (!wanted) return null
        return ProgrammeEntity(channelKey = channel!!.lowercase(), start = start!!, stop = stop!!,
            title = title ?: "No title", description = desc)
    }

    /** "20241220120000 +0100" -> epoch millis. */
    fun parseTime(s: String?): Long? {
        if (s == null || s.length < 12) return null
        fun n(a: Int, b: Int) = if (b <= s.length) s.substring(a, b).toIntOrNull() else 0
        val y = n(0, 4) ?: return null
        val mo = n(4, 6) ?: return null
        val d = n(6, 8) ?: return null
        val h = n(8, 10) ?: return null
        val mi = n(10, 12) ?: return null
        val se = (if (s.length >= 14) n(12, 14) else 0) ?: 0
        var t = daysFromCivil(y, mo, d) * 86_400_000L + (h * 3600L + mi * 60L + se) * 1000L
        val rest = if (s.length > 14) s.substring(14).trim() else ""
        if (rest.length >= 5 && (rest[0] == '+' || rest[0] == '-')) {
            val oh = rest.substring(1, 3).toIntOrNull() ?: 0
            val om = rest.substring(3, 5).toIntOrNull() ?: 0
            val off = (oh * 60L + om) * 60_000L
            t -= if (rest[0] == '+') off else -off
        }
        return t
    }

    private fun daysFromCivil(year: Int, m: Int, d: Int): Long {
        val y = if (m <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }
}
