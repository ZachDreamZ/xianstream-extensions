package app.xianstream.extension.all.youtubedonghua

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
 * Official YouTube Donghua Channels extension for XianStream (libVersion 2.0).
 *
 * Reads public YouTube Atom XML feeds (`https://www.youtube.com/feeds/videos.xml?channel_id=...`)
 * from official animation publisher channels and resolves playable streams via a configurable
 * Piped-compatible JSON API endpoint.
 */
class YouTubeDonghuaSource : HttpSource(), ConfigurableSource, VideoSource {

    override val name: String = "Official YouTube Donghua"
    override val baseUrl: String = "https://www.youtube.com"
    override val lang: String = "all"
    override val supportsLatest: Boolean = true

    private val prefs by lazy { getSourcePreferences() }

    private fun configuredChannels(): List<ChannelSpec> {
        val raw = prefs.getString(PREF_CHANNELS, DEFAULT_CHANNELS).orEmpty()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line ->
                val parts = line.split("|", limit = 2)
                if (parts.size == 2) {
                    ChannelSpec(title = parts[0].trim(), channelId = parts[1].trim())
                } else {
                    ChannelSpec(title = line, channelId = line)
                }
            }
            .toList()
            .ifEmpty { parseDefaultChannels() }
    }

    private fun parseDefaultChannels(): List<ChannelSpec> =
        DEFAULT_CHANNELS.lineSequence().mapNotNull { line ->
            val parts = line.split("|", limit = 2)
            if (parts.size == 2) ChannelSpec(parts[0].trim(), parts[1].trim()) else null
        }.toList()

    private fun pipedApiBase(): String =
        prefs.getString(PREF_PIPED_API, DEFAULT_PIPED_API)
            .orEmpty()
            .trim()
            .trimEnd('/')
            .ifBlank { DEFAULT_PIPED_API }

    override suspend fun getPopularManga(page: Int): MangasPage = withContext(Dispatchers.IO) {
        val list = configuredChannels().map { ch ->
            SManga.create().apply {
                url = "/feeds/videos.xml?channel_id=${ch.channelId}"
                title = ch.title
                author = "Official YouTube Channel"
                status = SManga.ONGOING
                description = "Official YouTube Donghua channel feed (${ch.channelId})."
                genre = "Donghua, Official YouTube"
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
        val filtered = if (query.isBlank()) {
            all
        } else {
            all.filter { it.title.contains(query, ignoreCase = true) }
        }
        MangasPage(filtered, hasNextPage = false)
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = withContext(Dispatchers.IO) {
        val feedUrl = if (manga.url.startsWith("http")) manga.url else "$baseUrl${manga.url}"
        val xml = executeText(feedUrl)
        val parsed = parseAtomFeed(xml)

        val updatedManga = if (fetchDetails) {
            SManga.create().apply {
                url = manga.url
                title = parsed.channelTitle.ifBlank { manga.title }
                author = parsed.channelTitle.ifBlank { "Official YouTube Channel" }
                thumbnail_url = parsed.entries.firstOrNull()?.thumbnailUrl ?: manga.thumbnail_url
                status = SManga.ONGOING
                description = "Official YouTube Donghua feed with ${parsed.entries.size} recent videos."
                genre = "Donghua, Official YouTube"
                initialized = true
            }
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters) {
            val total = parsed.entries.size
            parsed.entries.mapIndexed { idx, entry ->
                SChapter.create().apply {
                    url = entry.videoId
                    name = entry.title
                    chapter_number = (total - idx).toFloat()
                    scanlator = parsed.channelTitle.ifBlank { "YouTube Official" }
                    date_upload = entry.publishedAt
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

    override suspend fun getVideoList(chapter: SChapter): List<Video> = withContext(Dispatchers.IO) {
        val videoId = chapter.url.substringAfter("v=").substringBefore("&").trim()
        val videos = mutableListOf<Video>()

        runCatching {
            val apiUrl = "${pipedApiBase()}/streams/$videoId"
            val payload = executeText(apiUrl)
            val root = JSONObject(payload)

            val subtitles = mutableListOf<SubtitleTrack>()
            val subArr = root.optJSONArray("subtitles")
            if (subArr != null) {
                for (i in 0 until subArr.length()) {
                    val sub = subArr.optJSONObject(i) ?: continue
                    val subUrl = sub.optString("url")
                    val subLang = sub.optString("name", sub.optString("code", "CC"))
                    if (subUrl.isNotBlank()) {
                        subtitles.add(SubtitleTrack(url = subUrl, lang = subLang))
                    }
                }
            }

            val hls = root.optString("hls")
            if (hls.isNotBlank()) {
                videos.add(
                    Video(
                        url = hls,
                        quality = "Auto HLS (Lossless Master)",
                        videoUrl = hls,
                        headers = headers,
                        subtitleTracks = subtitles,
                    ),
                )
            }

            val streams = root.optJSONArray("videoStreams")
            if (streams != null) {
                for (i in 0 until streams.length()) {
                    val s = streams.optJSONObject(i) ?: continue
                    val streamUrl = s.optString("url")
                    val videoOnly = s.optBoolean("videoOnly", true)
                    val quality = s.optString("quality", "Video")
                    val format = s.optString("format", "MP4")
                    if (streamUrl.isNotBlank() && !videoOnly) {
                        videos.add(
                            Video(
                                url = streamUrl,
                                quality = "$quality ($format)",
                                videoUrl = streamUrl,
                                headers = headers,
                                subtitleTracks = subtitles,
                            ),
                        )
                    }
                }
            }
        }

        if (videos.isEmpty()) {
            val watchUrl = "https://www.youtube.com/watch?v=$videoId"
            videos.add(
                Video(
                    url = watchUrl,
                    quality = "YouTube Watch URL (Configure Piped API for Direct Stream)",
                    videoUrl = watchUrl,
                    headers = headers,
                ),
            )
        }
        videos
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val ctx = screen.context
        EditTextPreference(ctx).apply {
            key = PREF_CHANNELS
            title = "Official YouTube Channels (Name|ChannelID per line)"
            summary = "Customize which official YouTube Donghua channels appear in Browse"
            setDefaultValue(DEFAULT_CHANNELS)
            dialogTitle = "YouTube Channels (Name|ChannelID)"
        }.also(screen::addPreference)

        EditTextPreference(ctx).apply {
            key = PREF_PIPED_API
            title = "Piped-Compatible Stream Resolver API"
            summary = "API base URL used to resolve direct HLS/MP4 streams for playback"
            setDefaultValue(DEFAULT_PIPED_API)
            dialogTitle = "Piped API Base URL"
        }.also(screen::addPreference)
    }

    private fun executeText(url: String): String {
        val req = Request.Builder().url(url).headers(headers).build()
        return client.newCall(req).execute().use { resp ->
            resp.body?.string().orEmpty()
        }
    }

    private fun parseAtomFeed(xml: String): ParsedFeed {
        if (xml.isBlank()) return ParsedFeed("", emptyList())
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        var channelTitle = ""
        val entries = mutableListOf<FeedEntry>()
        var inEntry = false
        var title = ""
        var videoId = ""
        var published = 0L
        var thumb: String? = null

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "entry" -> {
                            inEntry = true
                            title = ""
                            videoId = ""
                            published = 0L
                            thumb = null
                        }
                        "title" -> {
                            val text = parser.nextText().trim()
                            if (inEntry) title = text else if (channelTitle.isBlank()) channelTitle = text
                        }
                        "yt:videoId" -> if (inEntry) videoId = parser.nextText().trim()
                        "published" -> if (inEntry) published = parseIsoDate(parser.nextText().trim())
                        "media:thumbnail" -> if (inEntry && thumb == null) {
                            thumb = parser.getAttributeValue(null, "url")
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "entry" && inEntry) {
                        if (videoId.isNotBlank()) {
                            entries.add(
                                FeedEntry(
                                    title = title.ifBlank { videoId },
                                    videoId = videoId,
                                    thumbnailUrl = thumb ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                                    publishedAt = published,
                                ),
                            )
                        }
                        inEntry = false
                    }
                }
            }
            event = parser.next()
        }
        return ParsedFeed(channelTitle, entries)
    }

    private fun parseIsoDate(iso: String): Long = runCatching {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        sdf.parse(iso)?.time ?: 0L
    }.getOrDefault(0L)

    private data class ChannelSpec(val title: String, val channelId: String)
    private data class FeedEntry(
        val title: String,
        val videoId: String,
        val thumbnailUrl: String,
        val publishedAt: Long,
    )
    private data class ParsedFeed(val channelTitle: String, val entries: List<FeedEntry>)

    companion object {
        private const val PREF_CHANNELS = "pref_yt_donghua_channels"
        private const val PREF_PIPED_API = "pref_yt_piped_api"
        private const val DEFAULT_PIPED_API = "https://pipedapi.kavin.rocks"
        private const val DEFAULT_CHANNELS =
            "Made By Bilibili (Official)|UCQFyMGc6h30NMCd6HCk0ZPA\n" +
                "Tencent Video Animation (Official)|UCdpiId0eJGnnIvfhpbJIM1w\n" +
                "YOUKU English Animation (Official)|UCchwDzxtmHTQOjh33CMxXgA\n" +
                "iQIYI Animation (Official)|UCQe8YEJaNoqWQCiw0p6XjXg\n" +
                "Muse Asia (Official)|UCGbshtvS9t-8CW11W7TooQg\n" +
                "Muse Philippines (Official)|UCqScTt-VAg99JuGt6RxfWWw\n" +
                "Ani-One Asia (Official)|UC0wNSTMWIL3qaorLx0jie6A"
    }
}
