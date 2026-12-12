package app.xianstream.extension.all.donghuakai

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
import okhttp3.Headers
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * DonghuaKai extension for XianStream (libVersion 2.0).
 *
 * DonghuaKai is a multi-source aggregator SPA backed by a public JSON API:
 * series lists/search/detail come from `/api/series` and `/api/home`, and
 * per-episode playback sources come from `/api/watch/<slug>/<num>/token`
 * (Dailymotion embeds, resolved to HLS via Dailymotion player metadata).
 */
class DonghuaKaiSource : HttpSource(), VideoSource {

    override val name: String = "DonghuaKai"
    override val baseUrl: String = "https://donghuakai.com"
    override val lang: String = "en"
    override val supportsLatest: Boolean = true

    override suspend fun getPopularManga(page: Int): MangasPage = withContext(Dispatchers.IO) {
        seriesPage(page)
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage = withContext(Dispatchers.IO) {
        if (page <= 1) {
            val root = parseJsonObject(executeText("$baseUrl/api/home"))
            val latest = root.optJSONArray("donghuaLatest") ?: JSONArray()
            MangasPage(parseSeriesArray(latest), hasNextPage = latest.length() > 0)
        } else {
            seriesPage(page - 1)
        }
    }

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext seriesPage(page)
        val encoded = URLEncoder.encode(query, "UTF-8")
        val root = parseJsonObject(executeText("$baseUrl/api/series?search=$encoded&page=$page&limit=$PAGE_SIZE"))
        MangasPage(parseSeriesArray(root.optJSONArray("data") ?: JSONArray()), hasNextPage = hasNext(root, page))
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = withContext(Dispatchers.IO) {
        if (!fetchDetails && !fetchChapters) return@withContext SMangaUpdate(manga, chapters)
        val slug = seriesSlug(manga.url)
        val root = parseJsonObject(executeText("$baseUrl/api/series/$slug"))
        val series = root.optJSONObject("series") ?: root

        val updatedManga = if (fetchDetails) parseDetails(series, manga) else manga
        val updatedChapters = if (fetchChapters) parseEpisodes(root, slug) else chapters
        SMangaUpdate(updatedManga, updatedChapters)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> =
        getVideoList(chapter).mapIndexed { index, video ->
            Page(index = index, url = video.url, imageUrl = video.videoUrl ?: video.url)
        }

    override suspend fun getVideoList(chapter: SChapter): List<Video> = withContext(Dispatchers.IO) {
        val segments = chapter.url.trim('/').split('/').filter { it.isNotBlank() }
        val slug = segments.getOrNull(1) ?: seriesSlug(chapter.url)
        val number = segments.lastOrNull()?.substringBefore('?') ?: ""

        val videos = mutableListOf<Video>()
        runCatching {
            val root = parseJsonObject(executeText("$baseUrl/api/watch/$slug/$number/token"))
            val sources = root.optJSONObject("sources") ?: JSONObject()
            val embeds = linkedMapOf<String, String>()
            for (server in sources.keys()) {
                val items = sources.optJSONArray(server) ?: continue
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val embedUrl = item.optString("embed_url").trim()
                    if (embedUrl.isBlank() || embeds.containsKey(embedUrl)) continue
                    val language = item.optString("language")
                    val label = item.optString("label")
                    val prefix = listOf(language, label)
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .joinToString(" • ")
                    embeds[embedUrl] = prefix
                }
            }

            val sortedEmbeds = embeds.entries.sortedBy { (embedUrl, _) ->
                if (embedUrl.contains("dailymotion", ignoreCase = true)) 0 else 1
            }
            for ((embedUrl, prefix) in sortedEmbeds) {
                val accessId = DM_SHORT_ID.find(embedUrl)?.groupValues?.get(1)
                if (accessId != null) {
                    runCatching { videos += resolveDailymotion(accessId, prefix) }
                }
            }
            if (videos.isEmpty()) {
                for ((embedUrl, prefix) in sortedEmbeds) {
                    val quality = when {
                        prefix.isBlank() -> "External Embed (WebView)"
                        else -> "$prefix • External Embed (WebView)"
                    }
                    videos += Video(
                        url = embedUrl,
                        quality = quality,
                        videoUrl = embedUrl,
                        headers = headers,
                    )
                }
            }
        }

        if (videos.isEmpty()) {
            val pageUrl = absolute(chapter.url)
            videos += Video(
                url = pageUrl,
                quality = "Episode Page (No Direct Stream)",
                videoUrl = pageUrl,
                headers = headers,
            )
        }
        videos.distinctBy { it.videoUrl ?: it.url }
    }

    // ------------------------------------------------------------------ listings

    private fun seriesPage(page: Int): MangasPage {
        val root = parseJsonObject(executeText("$baseUrl/api/series?page=$page&limit=$PAGE_SIZE"))
        return MangasPage(
            parseSeriesArray(root.optJSONArray("data") ?: JSONArray()),
            hasNextPage = hasNext(root, page),
        )
    }

    private fun hasNext(root: JSONObject, page: Int): Boolean {
        val pages = root.optInt("pages", 0)
        if (pages > 0) return page < pages
        return (root.optJSONArray("data")?.length() ?: 0) >= PAGE_SIZE
    }

    private fun parseSeriesArray(array: JSONArray): List<SManga> {
        val result = mutableListOf<SManga>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val slug = item.optString("slug")
            if (slug.isBlank()) continue
            result += SManga.create().apply {
                url = "/series/$slug"
                title = cleanText(item.optString("title"))
                thumbnail_url = item.optString("cover_url").ifBlank { item.optString("backdrop_url") }
                    .ifBlank { null }
                status = mapStatus(item.optString("status"))
                genre = genresOf(item).ifBlank { null }
                initialized = false
            }
        }
        return result
    }

    // -------------------------------------------------------------------- details

    private fun parseDetails(series: JSONObject, fallback: SManga): SManga = SManga.create().apply {
        url = fallback.url
        title = cleanText(series.optString("title")).ifBlank { fallback.title }
        thumbnail_url = series.optString("cover_url").ifBlank { series.optString("backdrop_url") }
            .ifBlank { fallback.thumbnail_url }
        status = mapStatus(series.optString("status"))
        author = series.optString("studio").ifBlank { fallback.author }
        genre = genresOf(series).ifBlank { fallback.genre }
        description = cleanText(series.optString("description"))
            .take(4000)
            .ifBlank { fallback.description }
        initialized = true
    }

    private fun parseEpisodes(root: JSONObject, slug: String): List<SChapter> {
        val episodes = root.optJSONArray("episodes") ?: root.optJSONArray("eps") ?: JSONArray()
        val chapters = mutableListOf<SChapter>()
        for (i in 0 until episodes.length()) {
            val item = episodes.optJSONObject(i) ?: continue
            val rawNum = item.optString("num").ifBlank { item.optString("number") }.trim()
            val numVal = rawNum.toFloatOrNull() ?: item.optDouble("num", item.optDouble("number", -1.0)).toFloat()
            if (numVal < 0f) continue
            val urlNum = rawNum.ifBlank {
                if (numVal == numVal.toInt().toFloat()) numVal.toInt().toString() else numVal.toString()
            }
            val title = cleanText(item.optString("title"))
            val dateText = listOf("aired_at", "release_date", "air_date", "date")
                .firstNotNullOfOrNull { key -> item.optString(key).ifBlank { null } }
                .orEmpty()
            chapters += SChapter.create().apply {
                url = "/watch/$slug/$urlNum"
                name = title.ifBlank { "Episode $urlNum" }
                chapter_number = numVal
                date_upload = parseIsoDate(dateText)
            }
        }
        chapters.forEachIndexed { index, chapter ->
            if (chapter.chapter_number < 0f) {
                chapter.chapter_number = (chapters.size - index).toFloat()
            }
        }
        return chapters
    }

    private fun genresOf(item: JSONObject): String {
        val array = item.optJSONArray("genres")
        if (array != null) {
            val names = mutableListOf<String>()
            for (i in 0 until array.length()) {
                val fromObject = array.optJSONObject(i)?.optString("name").orEmpty()
                val fromString = array.optString(i)
                val value = cleanText(fromObject.ifBlank { fromString })
                if (value.isNotBlank()) names += value
            }
            if (names.isNotEmpty()) return names.distinct().joinToString(", ")
        }
        return cleanText(item.optString("genre"))
    }

    // ------------------------------------------------------------------ playback

    private fun parseJsonObject(raw: String): JSONObject =
        if (raw.isNotBlank() && raw.trimStart().startsWith("{")) {
            runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        } else {
            JSONObject()
        }

    private fun dailymotionHeaders(): Headers = headers.newBuilder()
        .set("Referer", "https://www.dailymotion.com/")
        .set("Origin", "https://www.dailymotion.com")
        .build()

    private fun resolveDailymotion(accessId: String, prefix: String): List<Video> {
        val root = parseJsonObject(executeText("https://www.dailymotion.com/player/metadata/video/$accessId"))
        val qualities = root.optJSONObject("qualities") ?: return emptyList()
        val subtitles = parseSubtitles(root)
        val dmHeaders = dailymotionHeaders()
        val videos = mutableListOf<Video>()
        val seen = mutableSetOf<String>()
        val labelPrefix = prefix.ifBlank { null }?.let { "$it • " } ?: ""

        val auto = qualities.optJSONArray("auto")
        if (auto != null && auto.length() > 0) {
            val item = auto.optJSONObject(0)
            val streamUrl = item?.optString("url").orEmpty().trim()
            if (streamUrl.isNotBlank() && seen.add(streamUrl)) {
                videos += Video(
                    url = streamUrl,
                    quality = "${labelPrefix}Auto HLS",
                    videoUrl = streamUrl,
                    headers = dmHeaders,
                    subtitleTracks = subtitles,
                )
            }
        }

        val candidates = mutableListOf<Pair<Int, String>>()
        for (key in qualities.keys()) {
            if (key == "auto") continue
            val height = key.toIntOrNull() ?: 0
            val arr = qualities.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val streamUrl = item.optString("url").trim()
                if (streamUrl.isBlank() || !seen.add(streamUrl)) continue
                candidates += height to streamUrl
            }
        }
        candidates.sortedByDescending { it.first }.forEach { (height, streamUrl) ->
            videos += Video(
                url = streamUrl,
                quality = if (height > 0) "${labelPrefix}${height}p" else "${labelPrefix}Video",
                videoUrl = streamUrl,
                headers = dmHeaders,
                subtitleTracks = subtitles,
            )
        }
        return videos
    }

    private fun parseSubtitles(root: JSONObject): List<SubtitleTrack> {
        val result = mutableListOf<SubtitleTrack>()
        val seen = mutableSetOf<String>()
        val data = root.optJSONObject("subtitles")?.optJSONObject("data") ?: return result
        for (key in data.keys()) {
            val entry = data.optJSONObject(key) ?: continue
            val urls = entry.optJSONArray("urls") ?: continue
            if (urls.length() == 0) continue
            val subtitleUrl = urls.optString(0).trim()
            if (subtitleUrl.isBlank() || !seen.add(subtitleUrl)) continue
            result += SubtitleTrack(url = subtitleUrl, lang = entry.optString("label", key))
        }
        return result
    }

    // -------------------------------------------------------------------- helpers

    private fun executeText(url: String): String {
        val cleanUrl = url.trim().replace("\n", "").replace("\r", "")
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            return ""
        }
        val finalHeaders = if (headers["User-Agent"].isNullOrBlank()) {
            headers.newBuilder().set("User-Agent", "XianStream/2.0 (Android)").build()
        } else {
            headers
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
                val request = Request.Builder().url(cleanUrl).headers(finalHeaders).build()
                client.newCall(request).execute().use { resp ->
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

    private fun absolute(url: String): String = when {
        url.startsWith("http") -> url
        url.startsWith("/") -> baseUrl + url
        else -> "$baseUrl/$url"
    }

    private fun seriesSlug(url: String): String =
        url.trim().trimEnd('/').substringAfterLast('/').substringBefore('?')

    private fun cleanText(raw: String): String = unescape(
        raw
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]+>"""), " "),
    ).replace(Regex("""\s+"""), " ").trim()

    private fun unescape(raw: String): String {
        var text = raw
        text = NUMERIC_ENTITY.replace(text) { match ->
            match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
        }
        text = HEX_ENTITY.replace(text) { match ->
            match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
        }
        return text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&hellip;", "…")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&rsquo;", "’")
            .replace("&lsquo;", "‘")
            .replace("&ldquo;", "“")
            .replace("&rdquo;", "”")
    }

    private fun mapStatus(text: String): Int = when {
        text.contains("complete", ignoreCase = true) -> SManga.COMPLETED
        text.contains("ongoing", ignoreCase = true) -> SManga.ONGOING
        text.contains("hiatus", ignoreCase = true) -> SManga.ON_HIATUS
        text.contains("cancel", ignoreCase = true) -> SManga.CANCELLED
        else -> SManga.UNKNOWN
    }

    private fun parseIsoDate(raw: String): Long {
        val text = raw.trim()
        if (text.isBlank()) return 0L
        for (pattern in ISO_DATE_PATTERNS) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(text)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

    companion object {
        private const val PAGE_SIZE = 24

        private val DM_SHORT_ID = Regex(
            """(?:geo\.dailymotion\.com/player/[^"']*?[?&]video=|dailymotion\.com/(?:embed/)?video/|player\.dailymotion\.com/[^"']*?[?&]video=)([A-Za-z0-9]+)""",
            RegexOption.IGNORE_CASE,
        )

        private val NUMERIC_ENTITY = Regex("""&#(\d+);""")
        private val HEX_ENTITY = Regex("""&#[xX]([0-9a-fA-F]+);""")
        private val ISO_DATE_PATTERNS = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd",
        )
    }
}
