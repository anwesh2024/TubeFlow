package com.tubeflow.app.feed

import android.content.Context
import android.util.Xml
import com.tubeflow.app.security.CookieStore
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches latest YouTube channel updates via public RSS feeds (no login required)
 * and, when account cookies are imported, fetches personalized subscriptions via yt-dlp.
 */
class FeedFetcher(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cookieStore = CookieStore(context)

    fun getSavedChannels(): JSONArray {
        val raw = prefs.getString(KEY_CHANNELS, null)
        return if (raw.isNullOrBlank()) JSONArray() else runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
    }

    fun addChannel(input: String): JSONObject {
        val cleaned = input.trim()
        require(cleaned.isNotBlank()) { "Channel URL or ID is empty" }

        val channelId = resolveChannelId(cleaned)
            ?: throw IllegalArgumentException("Could not find YouTube channel ID. Paste a channel URL or UC... ID.")

        val feedUrl = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
        val xml = httpGet(feedUrl)
        val parsed = parseRssFeed(xml, channelId)
        val channelName = parsed.optString("channelTitle", channelId)

        val arr = getSavedChannels()
        for (i in 0 until arr.length()) {
            if (arr.getJSONObject(i).optString("id") == channelId) {
                return arr.getJSONObject(i)
            }
        }
        val entry = JSONObject().apply {
            put("id", channelId)
            put("name", channelName)
            put("url", "https://www.youtube.com/channel/$channelId")
        }
        arr.put(entry)
        prefs.edit().putString(KEY_CHANNELS, arr.toString()).apply()
        return entry
    }

    fun removeChannel(channelId: String) {
        val old = getSavedChannels()
        val updated = JSONArray()
        for (i in 0 until old.length()) {
            val obj = old.getJSONObject(i)
            if (obj.optString("id") != channelId) updated.put(obj)
        }
        prefs.edit().putString(KEY_CHANNELS, updated.toString()).apply()
    }

    fun fetchAllFeeds(): JSONObject {
        val items = mutableListOf<JSONObject>()
        var usedAccountFeed = false

        // 1. If cookies exist, fetch real personalized Subscriptions feed via yt-dlp
        if (cookieStore.hasCookies()) {
            runCatching {
                cookieStore.withTempCookieFile { cookieFile ->
                    if (cookieFile == null) return@withTempCookieFile
                    val req = YoutubeDLRequest("https://www.youtube.com/feed/subscriptions").apply {
                        addOption("--flat-playlist")
                        addOption("--dump-single-json")
                        addOption("--playlist-end", "20")
                        addOption("--cookies", cookieFile.absolutePath)
                        addOption("--socket-timeout", "15")
                    }
                    val resp = YoutubeDL.getInstance().execute(req)
                    val outText = resp.out.orEmpty()
                    if (resp.exitCode == 0 && outText.isNotBlank()) {
                        val root = JSONObject(outText)
                        val entries = root.optJSONArray("entries") ?: JSONArray()
                        for (i in 0 until entries.length()) {
                            val e = entries.optJSONObject(i) ?: continue
                            val id = e.optString("id", "")
                            if (id.isBlank()) continue
                            items.add(
                                JSONObject().apply {
                                    put("videoId", id)
                                    put("url", "https://www.youtube.com/watch?v=$id")
                                    put("title", e.optString("title", "Video"))
                                    put("channel", e.optString("uploader", e.optString("channel", "YouTube")))
                                    put("thumbnail", "https://i.ytimg.com/vi/$id/hqdefault.jpg")
                                    put("published", e.optString("upload_date", ""))
                                    put("source", "account")
                                }
                            )
                        }
                        usedAccountFeed = items.isNotEmpty()
                    }
                }
            }
        }

        // 2. Always merge public RSS updates from channels added by the user
        val channels = getSavedChannels()
        for (i in 0 until channels.length()) {
            val ch = channels.optJSONObject(i) ?: continue
            val cid = ch.optString("id", "")
            if (cid.isBlank()) continue
            runCatching {
                val xml = httpGet("https://www.youtube.com/feeds/videos.xml?channel_id=$cid")
                val videos = parseRssFeed(xml, cid).optJSONArray("videos") ?: JSONArray()
                for (j in 0 until videos.length()) {
                    items.add(videos.getJSONObject(j))
                }
            }
        }

        val unique = items.distinctBy { it.optString("videoId") }
            .sortedByDescending { it.optString("published") }

        return JSONObject().apply {
            put("accountSynced", usedAccountFeed)
            put("channels", channels)
            put("videos", JSONArray().apply { unique.forEach { put(it) } })
        }
    }

    private fun resolveChannelId(input: String): String? {
        if (input.matches(Regex("^UC[\\w-]{20,}$"))) return input
        Regex("""youtube\.com/channel/(UC[\w-]{20,})""").find(input)?.let {
            return it.groupValues[1]
        }
        val url = when {
            input.startsWith("http://") || input.startsWith("https://") -> input
            input.startsWith("@") -> "https://www.youtube.com/$input"
            else -> "https://www.youtube.com/@$input"
        }
        return runCatching {
            val html = httpGet(url)
            Regex(""""channelId":"(UC[\w-]{20,})"""").find(html)?.groupValues?.get(1)
                ?: Regex("""itemprop="identifier" content="(UC[\w-]{20,})"""").find(html)?.groupValues?.get(1)
        }.getOrNull()
    }

    private fun parseRssFeed(xmlText: String, channelId: String): JSONObject {
        val videos = JSONArray()
        var channelTitle = channelId
        runCatching {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(xmlText))
            var event = parser.eventType
            var inEntry = false
            var tag = ""
            var videoId = ""
            var title = ""
            var published = ""
            var author = ""

            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        tag = parser.name.orEmpty()
                        if (tag == "entry") {
                            inEntry = true
                            videoId = ""
                            title = ""
                            published = ""
                            author = channelTitle
                        }
                    }

                    XmlPullParser.TEXT -> {
                        val txt = parser.text?.trim().orEmpty()
                        if (txt.isNotEmpty()) {
                            if (!inEntry && tag == "title") {
                                channelTitle = txt
                            } else if (inEntry) {
                                when (tag) {
                                    "videoId" -> videoId = txt
                                    "title" -> title = txt
                                    "published" -> published = txt
                                    "name" -> author = txt
                                }
                            }
                        }
                    }

                    XmlPullParser.END_TAG -> {
                        if (parser.name == "entry" && inEntry) {
                            if (videoId.isNotBlank()) {
                                videos.put(
                                    JSONObject().apply {
                                        put("videoId", videoId)
                                        put("url", "https://www.youtube.com/watch?v=$videoId")
                                        put("title", title)
                                        put("channel", author)
                                        put("thumbnail", "https://i.ytimg.com/vi/$videoId/hqdefault.jpg")
                                        put("published", published)
                                        put("source", "rss")
                                    }
                                )
                            }
                            inEntry = false
                        }
                        tag = ""
                    }
                }
                event = parser.next()
            }
        }
        return JSONObject().apply {
            put("channelTitle", channelTitle)
            put("videos", videos)
        }
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android) TubeFlow/1.0")
        }
        return try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val PREFS_NAME = "tubeflow_feeds"
        private const val KEY_CHANNELS = "saved_channels"
    }
}
