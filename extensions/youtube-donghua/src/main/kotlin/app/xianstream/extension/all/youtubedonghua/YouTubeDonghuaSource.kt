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
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Official YouTube Donghua Channels extension for XianStream (libVersion 2.0).
 *
 * Reads public YouTube Atom XML feeds (`https://www.youtube.com/feeds/videos.xml?channel_id=...`)
 * from 7 verified official animation publisher channels and resolves playable streams
 * dynamically across live Invidious v1 API instances (auto-discovered via api.invidious.io)
 * or a user-configured Piped/Invidious endpoint.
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

    private fun customResolverBase(): String =
        prefs.getString(PREF_RESOLVER_API, "")
            .orEmpty()
            .trim()
            .trimEnd('/')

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
        val trimmed = query.trim()
        val all = getPopularManga(1).mangas
        if (trimmed.isBlank()) {
            return@withContext MangasPage(all, hasNextPage = false)
        }
        val channelMatches = if (page <= 1) {
            all.filter { it.title.contains(trimmed, ignoreCase = true) }
        } else {
            emptyList()
        }
        val videoMatches = searchVideosViaResolver(trimmed, page)
        val combined = (channelMatches + videoMatches).distinctBy { it.url }
        MangasPage(combined, hasNextPage = videoMatches.size >= 15)
    }

    private fun searchVideosViaResolver(query: String, page: Int): List<SManga> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        for (instance in buildResolverCandidates().take(4)) {
            val invPayload = executeResilient("$instance/api/v1/search?q=$encoded&type=video&page=$page", maxAttempts = 1)
            if (invPayload.isNotBlank() && invPayload.trimStart().startsWith("[")) {
                val arr = runCatching { JSONArray(invPayload) }.getOrNull()
                if (arr != null && arr.length() > 0) {
                    lastWorkingInstance = instance
                    val out = mutableListOf<SManga>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val vid = obj.optString("videoId").trim()
                        if (vid.isBlank()) continue
                        out += SManga.create().apply {
                            url = "/watch?v=$vid"
                            title = obj.optString("title", vid)
                            author = obj.optString("author", "YouTube")
                            thumbnail_url = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                            description = obj.optString("description", "")
                            genre = "Donghua, YouTube Search"
                            status = SManga.COMPLETED
                        }
                    }
                    if (out.isNotEmpty()) return out
                }
            }
        }
        return emptyList()
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = withContext(Dispatchers.IO) {
        if (manga.url.contains("/watch?v=")) {
            val vid = manga.url.substringAfter("v=").substringBefore("&").trim()
            val updatedManga = if (fetchDetails) {
                SManga.create().apply {
                    url = manga.url
                    title = manga.title
                    author = manga.author ?: "YouTube"
                    thumbnail_url = manga.thumbnail_url ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                    description = manga.description.orEmpty()
                    genre = manga.genre ?: "Donghua, Official YouTube"
                    status = SManga.COMPLETED
                    initialized = true
                }
            } else {
                manga
            }
            val updatedChapters = if (fetchChapters) {
                listOf(
                    SChapter.create().apply {
                        url = vid
                        name = manga.title.ifBlank { "Watch Video" }
                        chapter_number = 1f
                        scanlator = manga.author ?: "YouTube"
                    },
                )
            } else {
                chapters
            }
            return@withContext SMangaUpdate(updatedManga, updatedChapters)
        }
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
        val candidates = buildResolverCandidates()

        for (instance in candidates) {
            val resolved = resolveViaInvidious(instance, videoId)
                .ifEmpty { resolveViaPiped(instance, videoId) }
            if (resolved.isNotEmpty()) {
                lastWorkingInstance = instance
                return@withContext resolved
            }
        }

        val watchUrl = "https://www.youtube.com/watch?v=$videoId"
        listOf(
            Video(
                url = watchUrl,
                quality = "YouTube Watch URL (Set custom Invidious/Piped URL in Settings)",
                videoUrl = watchUrl,
                headers = headers,
            ),
        )
    }

    private fun buildResolverCandidates(): List<String> {
        val list = LinkedHashSet<String>()
        val custom = customResolverBase()
        if (custom.isNotBlank()) list.add(custom)
        val sticky = lastWorkingInstance
        if (!sticky.isNullOrBlank()) list.add(sticky)

        // Auto-discover healthy API-enabled Invidious instances (cached for 15 minutes)
        val now = System.currentTimeMillis()
        val discovered = if (cachedDiscoveredInstances.isNotEmpty() && now - cachedDiscoveredAtMs < INSTANCE_CACHE_TTL_MS) {
            cachedDiscoveredInstances
        } else {
            runCatching {
                val raw = executeText("https://api.invidious.io/instances.json?sort_by=health")
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until minOf(arr.length(), 10)) {
                        val entry = arr.optJSONArray(i) ?: continue
                        val meta = entry.optJSONObject(1) ?: continue
                        if (meta.optBoolean("api", false)) {
                            val uri = meta.optString("uri").trimEnd('/')
                            if (uri.startsWith("https://")) add(uri)
                        }
                    }
                }.also { fresh ->
                    if (fresh.isNotEmpty()) {
                        cachedDiscoveredInstances = fresh
                        cachedDiscoveredAtMs = now
                    }
                }
            }.getOrDefault(cachedDiscoveredInstances)
        }
        discovered.forEach { list.add(it) }

        FALLBACK_INVIDIOUS_INSTANCES.forEach { list.add(it) }
        return list.toList()
    }

    private fun resolveViaInvidious(instance: String, videoId: String): List<Video> = runCatching {
        val payload = executeResilient("$instance/api/v1/videos/$videoId", maxAttempts = 1)
        if (payload.isBlank() || !payload.trimStart().startsWith("{")) return@runCatching emptyList()
        val root = JSONObject(payload)
        if (root.has("error")) return@runCatching emptyList()

        val subs = mutableListOf<SubtitleTrack>()
        val captions = root.optJSONArray("captions")
        if (captions != null) {
            for (i in 0 until captions.length()) {
                val c = captions.optJSONObject(i) ?: continue
                val relUrl = c.optString("url")
                val label = c.optString("label", "CC")
                if (relUrl.isNotBlank()) {
                    val fullUrl = if (relUrl.startsWith("http")) relUrl else "$instance$relUrl"
                    subs.add(SubtitleTrack(url = fullUrl, lang = label))
                }
            }
        }

        val videos = mutableListOf<Video>()
        val hlsUrl = root.optString("hlsUrl")
        if (hlsUrl.isNotBlank()) {
            videos.add(
                Video(
                    url = hlsUrl,
                    quality = "Auto HLS (Invidious)",
                    videoUrl = hlsUrl,
                    headers = headers,
                    subtitleTracks = subs,
                ),
            )
        }

        val formatStreams = root.optJSONArray("formatStreams")
        if (formatStreams != null) {
            for (i in formatStreams.length() - 1 downTo 0) {
                val s = formatStreams.optJSONObject(i) ?: continue
                val streamUrl = s.optString("url")
                val quality = s.optString("qualityLabel", s.optString("quality", "MP4"))
                val container = s.optString("container", "mp4").uppercase()
                if (streamUrl.isNotBlank()) {
                    videos.add(
                        Video(
                            url = streamUrl,
                            quality = "$quality ($container)",
                            videoUrl = streamUrl,
                            headers = headers,
                            subtitleTracks = subs,
                        ),
                    )
                }
            }
        }
        sortVideosByQuality(videos)
    }.getOrDefault(emptyList())

    private fun resolveViaPiped(instance: String, videoId: String): List<Video> = runCatching {
        val payload = executeResilient("$instance/streams/$videoId", maxAttempts = 1)
        if (payload.isBlank() || !payload.trimStart().startsWith("{")) return@runCatching emptyList()
        val root = JSONObject(payload)
        if (root.has("error")) return@runCatching emptyList()

        val subs = mutableListOf<SubtitleTrack>()
        val subArr = root.optJSONArray("subtitles")
        if (subArr != null) {
            for (i in 0 until subArr.length()) {
                val sub = subArr.optJSONObject(i) ?: continue
                val subUrl = sub.optString("url")
                val subLang = sub.optString("name", sub.optString("code", "CC"))
                if (subUrl.isNotBlank()) {
                    subs.add(SubtitleTrack(url = subUrl, lang = subLang))
                }
            }
        }

        val videos = mutableListOf<Video>()
        val hls = root.optString("hls")
        if (hls.isNotBlank()) {
            videos.add(
                Video(
                    url = hls,
                    quality = "Auto HLS (Piped)",
                    videoUrl = hls,
                    headers = headers,
                    subtitleTracks = subs,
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
                            subtitleTracks = subs,
                        ),
                    )
                }
            }
        }
        sortVideosByQuality(videos)
    }.getOrDefault(emptyList())

    private fun sortVideosByQuality(videos: List<Video>): List<Video> {
        val hls = videos.filter { it.quality.contains("HLS", ignoreCase = true) }
        val direct = videos.filterNot { it.quality.contains("HLS", ignoreCase = true) }
            .sortedByDescending { v -> RES_REGEX.find(v.quality)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
        return (hls + direct).distinctBy { it.videoUrl ?: it.url }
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
            key = PREF_RESOLVER_API
            title = "Custom Invidious / Piped API Base URL (Optional)"
            summary = "Leave blank to auto-discover healthy public Invidious instances"
            dialogTitle = "Resolver Base URL (https://...)"
        }.also(screen::addPreference)
    }

    private fun executeText(url: String): String = executeResilient(url)

    private fun executeResilient(
        url: String,
        reqHeaders: okhttp3.Headers = headers,
        method: String = "GET",
        body: okhttp3.RequestBody? = null,
        maxAttempts: Int = 3,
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
        val limit = maxAttempts.coerceIn(1, backoffs.size)
        for (attempt in 0 until limit) {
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

    private fun parseIsoDate(iso: String): Long {
        val text = iso.trim()
        if (text.isBlank()) return 0L
        for (pattern in ISO_PATTERNS) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(text)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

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
        private const val PREF_RESOLVER_API = "pref_yt_resolver_api"
        private const val INSTANCE_CACHE_TTL_MS = 15L * 60L * 1000L

        @Volatile
        private var cachedDiscoveredInstances: List<String> = emptyList()

        @Volatile
        private var cachedDiscoveredAtMs: Long = 0L

        @Volatile
        private var lastWorkingInstance: String? = null

        private val RES_REGEX = Regex("""(\d+)p""", RegexOption.IGNORE_CASE)
        private val ISO_PATTERNS = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd",
        )
        private val FALLBACK_INVIDIOUS_INSTANCES = listOf(
            "https://inv.nadeko.net",
            "https://yewtu.be",
            "https://inv.thepixora.com",
        )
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
