package app.xianstream.extension.all.rssvideofeed

import android.util.Xml
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.VideoSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.model.SubtitleTrack
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Universal RSS / MRSS / Atom / JSON Feed v1.1 Video Extension for XianStream (libVersion 2.0).
 *
 * Add one or more lawful feed URLs in Extension Settings (`Title|https://...` per line).
 * Supports RSS `<enclosure>`, Media RSS `<media:content>`, and JSON Feed `attachments[]`.
 */
class RssJsonVideoSource : HttpSource(), ConfigurableSource, VideoSource {

    override val name: String = "RSS & JSON Video Feeds"
    override val baseUrl: String = "https://jsonfeed.org"
    override val lang: String = "all"
    override val supportsLatest: Boolean = true

    private val prefs by lazy { getSourcePreferences() }

    private fun configuredFeeds(): List<FeedSpec> {
        val raw = prefs.getString(PREF_FEEDS, "").orEmpty()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line ->
                val parts = line.split("|", limit = 2)
                if (parts.size == 2) {
                    FeedSpec(title = parts[0].trim(), url = parts[1].trim())
                } else {
                    val host = line.substringAfter("://").substringBefore("/")
                    FeedSpec(title = host.ifBlank { "Video Feed" }, url = line)
                }
            }
            .toList()
    }

    override suspend fun getPopularManga(page: Int): MangasPage = withContext(Dispatchers.IO) {
        val feeds = configuredFeeds()
        if (feeds.isEmpty()) {
            val hint = SManga.create().apply {
                url = "setup://rss"
                title = "Configure RSS / JSON Feed URLs in Extension Settings"
                description = "Open Extension Settings and add one feed per line: Title|https://example.com/feed.xml or feed.json"
                status = SManga.UNKNOWN
            }
            return@withContext MangasPage(listOf(hint), hasNextPage = false)
        }
        val list = feeds.map { feed ->
            SManga.create().apply {
                url = feed.url
                title = feed.title
                status = SManga.ONGOING
                description = "Video feed: ${feed.url}"
                genre = "RSS, JSON Feed, Video"
            }
        }
        MangasPage(list, hasNextPage = false)
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage = getPopularManga(page)

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = withContext(Dispatchers.IO) {
        val all = getPopularManga(page).mangas
        val filtered = if (query.isBlank()) all else all.filter { it.title.contains(query, ignoreCase = true) }
        MangasPage(filtered, hasNextPage = false)
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = withContext(Dispatchers.IO) {
        if (manga.url.startsWith("setup://")) {
            return@withContext SMangaUpdate(manga, emptyList())
        }
        val body = executeText(manga.url).trim()
        val parsed = if (body.startsWith("{")) parseJsonFeed(body) else parseRssFeed(body)

        val updatedManga = if (fetchDetails) {
            SManga.create().apply {
                url = manga.url
                title = parsed.title.ifBlank { manga.title }
                thumbnail_url = parsed.coverUrl ?: manga.thumbnail_url
                description = parsed.description.ifBlank { manga.description }
                status = SManga.ONGOING
                genre = "RSS, JSON Feed, Donghua"
                initialized = true
            }
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters) {
            val total = parsed.episodes.size
            parsed.episodes.mapIndexed { idx, ep ->
                SChapter.create().apply {
                    url = ep.packedPayload()
                    name = ep.title
                    chapter_number = (total - idx).toFloat()
                    scanlator = parsed.title.ifBlank { "Feed" }
                    date_upload = ep.dateUpload
                }
            }
        } else {
            chapters
        }

        SMangaUpdate(updatedManga, updatedChapters)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        return getVideoList(chapter).mapIndexed { index, video ->
            Page(index = index, url = video.url, imageUrl = video.videoUrl ?: video.url)
        }
    }

    override suspend fun getVideoList(chapter: SChapter): List<Video> {
        val parts = chapter.url.split("||")
        val streamUrl = parts.firstOrNull().orEmpty().trim()
        val subUrl = parts.getOrNull(1)?.trim().orEmpty()
        if (streamUrl.isBlank()) return emptyList()

        val subs = subUrl.split(";;")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .mapIndexed { idx, u ->
                val lbl = u.substringAfterLast('/').substringBefore('?').substringBeforeLast('.').ifBlank { "Subtitle ${idx + 1}" }
                SubtitleTrack(u, lbl)
            }
        val label = when {
            streamUrl.contains(".m3u8", ignoreCase = true) -> "HLS Stream (Original)"
            streamUrl.contains(".mpd", ignoreCase = true) -> "DASH Stream (Original)"
            streamUrl.contains(".mkv", ignoreCase = true) -> "MKV Direct (Lossless)"
            else -> "Direct Video (Lossless)"
        }
        return listOf(
            Video(
                url = streamUrl,
                quality = label,
                videoUrl = streamUrl,
                headers = headers,
                subtitleTracks = subs,
            ),
        )
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val ctx = screen.context
        EditTextPreference(ctx).apply {
            key = PREF_FEEDS
            title = "RSS / MRSS / JSON Feed URLs (one per line)"
            summary = "Format: Series Title|https://example.com/feed.xml (or .json)"
            dialogTitle = "Video Feed URLs"
        }.also(screen::addPreference)
    }

    private fun executeText(url: String): String = executeResilient(url)

    private fun executeResilient(
        url: String,
        reqHeaders: okhttp3.Headers = headers,
        method: String = "GET",
        body: okhttp3.RequestBody? = null,
    ): String {
        val cleanUrl = url.trim().replace("\n", "").replace("\r", "")
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            return ""
        }
        val finalHeaders = if (reqHeaders["User-Agent"].isNullOrBlank()) {
            reqHeaders.newBuilder().set("User-Agent", "XianStream/2.0 (Android)").build()
        } else {
            reqHeaders
        }
        var lastError: Exception? = null
        val backoffs = longArrayOf(0L, 400L, 1_000L)
        for (attempt in backoffs.indices) {
            if (backoffs[attempt] > 0L) {
                try {
                    Thread.sleep(backoffs[attempt])
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            try {
                val req = Request.Builder()
                    .url(cleanUrl)
                    .headers(finalHeaders)
                    .method(method, body)
                    .build()
                client.newCall(req).execute().use { resp ->
                    when {
                        resp.isSuccessful -> return resp.body?.string().orEmpty()
                        resp.code == 429 || resp.code in 502..504 -> {
                            val retryAfter = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 3L)
                            if (retryAfter != null) {
                                runCatching { Thread.sleep(retryAfter * 1000L) }
                            }
                            lastError = java.io.IOException("HTTP ${resp.code}")
                        }
                        else -> return ""
                    }
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (lastError != null) {
            return ""
        }
        return ""
    }

    private fun parseJsonFeed(text: String): ParsedFeed = runCatching {
        val root = JSONObject(text)
        val title = root.optString("title")
        val desc = root.optString("description")
        val icon = root.optString("icon").ifBlank { root.optString("favicon").ifBlank { null } }
        val items = root.optJSONArray("items")
        val episodes = mutableListOf<FeedEpisode>()
        if (items != null) {
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val epTitle = obj.optString("title", "Episode ${i + 1}")
                var videoUrl = obj.optString("video_url").ifBlank { obj.optString("url") }
                val subUrls = mutableListOf<String>()
                val attachments = obj.optJSONArray("attachments")
                if (attachments != null) {
                    for (j in 0 until attachments.length()) {
                        val att = attachments.optJSONObject(j) ?: continue
                        val attUrl = att.optString("url").trim()
                        val cleanPath = attUrl.substringBefore('?').lowercase()
                        val mime = att.optString("mime_type").lowercase()
                        when {
                            mime.startsWith("video/") || mime.contains("mpegurl") ||
                                cleanPath.endsWith(".mp4") || cleanPath.endsWith(".m3u8") ||
                                cleanPath.endsWith(".mkv") || cleanPath.endsWith(".webm") ->
                                videoUrl = attUrl
                            cleanPath.endsWith(".vtt") || cleanPath.endsWith(".srt") ||
                                cleanPath.endsWith(".ass") || cleanPath.endsWith(".ssa") ->
                                subUrls.add(attUrl)
                        }
                    }
                }
                val pubDate = parseFeedDate(
                    obj.optString("date_published").ifBlank { obj.optString("date_modified") },
                )
                if (videoUrl.isNotBlank()) {
                    episodes.add(FeedEpisode(epTitle, videoUrl, subUrls.distinct().joinToString(";;"), pubDate))
                }
            }
        }
        ParsedFeed(title, desc, icon, episodes)
    }.getOrElse { ParsedFeed("", "", null, emptyList()) }

    private fun parseRssFeed(xml: String): ParsedFeed {
        if (xml.isBlank()) return ParsedFeed("", "", null, emptyList())
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        var feedTitle = ""
        var feedDesc = ""
        var feedCover: String? = null
        val episodes = mutableListOf<FeedEpisode>()

        var inItem = false
        var itemTitle = ""
        var itemUrl = ""
        var itemSub = ""
        var itemDate = 0L

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "item", "entry" -> {
                        inItem = true
                        itemTitle = ""
                        itemUrl = ""
                        itemSub = ""
                        itemDate = 0L
                    }
                    "title" -> {
                        val t = parser.nextText().trim()
                        if (inItem) itemTitle = t else if (feedTitle.isBlank()) feedTitle = t
                    }
                    "description", "subtitle" -> {
                        val d = parser.nextText().trim()
                        if (!inItem && feedDesc.isBlank()) feedDesc = d
                    }
                    "itunes:image", "media:thumbnail" -> {
                        val href = parser.getAttributeValue(null, "href")
                            ?: parser.getAttributeValue(null, "url")
                        if (feedCover == null && !href.isNullOrBlank()) feedCover = href
                    }
                    "link" -> if (inItem) {
                        val rel = parser.getAttributeValue(null, "rel").orEmpty()
                        val href = parser.getAttributeValue(null, "href").orEmpty().trim()
                        val type = parser.getAttributeValue(null, "type").orEmpty().lowercase()
                        val clean = href.substringBefore('?').lowercase()
                        if (href.isNotBlank() && (rel.equals("enclosure", ignoreCase = true) || type.startsWith("video/") || clean.endsWith(".mp4") || clean.endsWith(".m3u8") || clean.endsWith(".mkv"))) {
                            if (itemUrl.isBlank() || type.startsWith("video/")) itemUrl = href
                        }
                    }
                    "enclosure", "media:content" -> if (inItem) {
                        val u = parser.getAttributeValue(null, "url").orEmpty().trim()
                        val type = parser.getAttributeValue(null, "type").orEmpty().lowercase()
                        val clean = u.substringBefore('?').lowercase()
                        if (u.isNotBlank()) {
                            if (type.startsWith("video/") || type.contains("mpegurl") ||
                                clean.endsWith(".mp4") || clean.endsWith(".m3u8") ||
                                clean.endsWith(".mkv") || clean.endsWith(".webm") || itemUrl.isBlank()
                            ) {
                                itemUrl = u
                            }
                        }
                    }
                    "media:subTitle", "podcast:transcript" -> if (inItem) {
                        val u = (parser.getAttributeValue(null, "href")
                            ?: parser.getAttributeValue(null, "url").orEmpty()).trim()
                        if (u.isNotBlank()) {
                            itemSub = if (itemSub.isBlank()) u else "$itemSub;;$u"
                        }
                    }
                    "pubDate", "published", "updated" -> if (inItem && itemDate == 0L) {
                        itemDate = parseFeedDate(parser.nextText().trim())
                    }
                }
                XmlPullParser.END_TAG -> if ((parser.name == "item" || parser.name == "entry") && inItem) {
                    if (itemUrl.isNotBlank()) {
                        episodes.add(FeedEpisode(itemTitle.ifBlank { "Episode" }, itemUrl, itemSub, itemDate))
                    }
                    inItem = false
                }
            }
            event = parser.next()
        }
        return ParsedFeed(feedTitle, feedDesc, feedCover, episodes)
    }

    private fun parseFeedDate(raw: String): Long {
        val text = raw.trim()
        if (text.isBlank()) return 0L
        for (pattern in listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd",
        )) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(text)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

    private data class FeedSpec(val title: String, val url: String)
    private data class FeedEpisode(
        val title: String,
        val videoUrl: String,
        val subtitleUrl: String,
        val dateUpload: Long,
    ) {
        fun packedPayload(): String = if (subtitleUrl.isBlank()) videoUrl else "$videoUrl||$subtitleUrl"
    }
    private data class ParsedFeed(
        val title: String,
        val description: String,
        val coverUrl: String?,
        val episodes: List<FeedEpisode>,
    )

    companion object {
        private const val PREF_FEEDS = "pref_rss_json_feeds"
    }
}
