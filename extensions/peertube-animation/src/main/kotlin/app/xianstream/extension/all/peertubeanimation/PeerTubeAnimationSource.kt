package app.xianstream.extension.all.peertubeanimation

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
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * PeerTube Open Animation extension for XianStream (libVersion 2.0).
 *
 * Connects to any public PeerTube instance's official REST API v1 to browse
 * Creative Commons & independent animation videos, resolving HLS playlists,
 * direct MP4 files, and WebVTT caption tracks.
 */
class PeerTubeAnimationSource : HttpSource(), ConfigurableSource, VideoSource {

    override val name: String = "PeerTube Open Animation"
    override val lang: String = "all"
    override val supportsLatest: Boolean = true

    private val prefs by lazy { getSourcePreferences() }

    override val baseUrl: String
        get() = prefs.getString(PREF_INSTANCE_URL, DEFAULT_INSTANCE)
            .orEmpty().trim().trimEnd('/').ifBlank { DEFAULT_INSTANCE }

    override suspend fun getPopularManga(page: Int): MangasPage =
        fetchVideos(endpoint = "/api/v1/videos?sort=-views&nsfw=false", page = page)

    override suspend fun getLatestUpdates(page: Int): MangasPage =
        fetchVideos(endpoint = "/api/v1/videos?sort=-publishedAt&nsfw=false", page = page)

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return getPopularManga(page)
        val q = URLEncoder.encode(trimmed, "UTF-8")
        return fetchVideos(endpoint = "/api/v1/search/videos?search=$q&nsfw=false", page = page)
    }

    private suspend fun fetchVideos(endpoint: String, page: Int): MangasPage = withContext(Dispatchers.IO) {
        val start = (page - 1) * PAGE_SIZE
        val apiUrl = "$baseUrl$endpoint&start=$start&count=$PAGE_SIZE"
        val root = parseJsonObject(executeText(apiUrl))
        val total = root.optInt("total", 0)
        val data = root.optJSONArray("data")

        val list = mutableListOf<SManga>()
        if (data != null) {
            for (i in 0 until data.length()) {
                val v = data.optJSONObject(i) ?: continue
                val uuid = v.optString("uuid")
                if (uuid.isBlank()) continue
                val thumbPath = v.optString("thumbnailPath")
                val channel = v.optJSONObject("channel")?.optString("displayName", "PeerTube") ?: "PeerTube"
                list.add(
                    SManga.create().apply {
                        url = "/videos/$uuid"
                        title = v.optString("name", uuid)
                        author = channel
                        description = v.optString("description", "")
                        thumbnail_url = if (thumbPath.isNotBlank()) "$baseUrl$thumbPath" else null
                        genre = "PeerTube, Open Animation"
                        status = SManga.COMPLETED
                    },
                )
            }
        }
        MangasPage(list, hasNextPage = start + list.size < total)
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = withContext(Dispatchers.IO) {
        val uuid = manga.url.removePrefix("/videos/").trim()
        val obj = parseJsonObject(executeText("$baseUrl/api/v1/videos/$uuid"))

        val updatedManga = if (fetchDetails) {
            val thumbPath = obj.optString("thumbnailPath")
            SManga.create().apply {
                url = manga.url
                title = obj.optString("name", manga.title)
                author = obj.optJSONObject("channel")?.optString("displayName", "PeerTube") ?: "PeerTube"
                description = obj.optString("description", manga.description ?: "")
                thumbnail_url = if (thumbPath.isNotBlank()) "$baseUrl$thumbPath" else manga.thumbnail_url
                genre = extractGenres(obj).ifBlank { "PeerTube, Open Animation" }
                status = SManga.COMPLETED
                initialized = true
            }
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters) {
            listOf(
                SChapter.create().apply {
                    url = uuid
                    name = obj.optString("name", "Watch Video")
                    chapter_number = 1f
                    scanlator = "PeerTube Direct"
                    date_upload = parseIsoDate(obj.optString("publishedAt"))
                },
            )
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
        val uuid = chapter.url.trim()
        val obj = parseJsonObject(executeText("$baseUrl/api/v1/videos/$uuid"))

        val subs = mutableListOf<SubtitleTrack>()
        runCatching {
            val capRoot = parseJsonObject(executeText("$baseUrl/api/v1/videos/$uuid/captions"))
            val capArr = capRoot.optJSONArray("data")
            if (capArr != null) {
                for (i in 0 until capArr.length()) {
                    val c = capArr.optJSONObject(i) ?: continue
                    val path = c.optString("captionPath")
                    val label = c.optJSONObject("language")?.optString("label", "CC") ?: "CC"
                    if (path.isNotBlank()) {
                        subs.add(SubtitleTrack(url = "$baseUrl$path", lang = label))
                    }
                }
            }
        }

        val videos = mutableListOf<Video>()
        val playlists = obj.optJSONArray("streamingPlaylists")
        if (playlists != null) {
            for (i in 0 until playlists.length()) {
                val pl = playlists.optJSONObject(i) ?: continue
                val hlsUrl = pl.optString("playlistUrl")
                if (hlsUrl.isNotBlank()) {
                    videos.add(
                        Video(
                            url = hlsUrl,
                            quality = "HLS Adaptive Master",
                            videoUrl = hlsUrl,
                            headers = headers,
                            subtitleTracks = subs,
                        ),
                    )
                }
                val plFiles = pl.optJSONArray("files")
                if (plFiles != null) {
                    for (j in 0 until plFiles.length()) {
                        val f = plFiles.optJSONObject(j) ?: continue
                        val fileUrl = f.optString("fileUrl").ifBlank { f.optString("fileDownloadUrl") }
                        val res = f.optJSONObject("resolution")?.optString("label", "MP4") ?: "MP4"
                        if (fileUrl.isNotBlank()) {
                            videos.add(
                                Video(
                                    url = fileUrl,
                                    quality = "$res Direct MP4",
                                    videoUrl = fileUrl,
                                    headers = headers,
                                    subtitleTracks = subs,
                                ),
                            )
                        }
                    }
                }
            }
        }

        val files = obj.optJSONArray("files")
        if (files != null) {
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val fileUrl = f.optString("fileUrl")
                val res = f.optJSONObject("resolution")?.optString("label", "MP4") ?: "MP4"
                if (fileUrl.isNotBlank()) {
                    videos.add(
                        Video(
                            url = fileUrl,
                            quality = "$res Direct MP4",
                            videoUrl = fileUrl,
                            headers = headers,
                            subtitleTracks = subs,
                        ),
                    )
                }
            }
        }
        val hlsList = videos.filter { it.quality.contains("HLS", ignoreCase = true) }
        val mp4List = videos.filterNot { it.quality.contains("HLS", ignoreCase = true) }
            .sortedByDescending { v -> Regex("""(\d+)p""").find(v.quality)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
        (hlsList + mp4List).distinctBy { it.videoUrl ?: it.url }
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        EditTextPreference(screen.context).apply {
            key = PREF_INSTANCE_URL
            title = "PeerTube Instance URL"
            summary = "Any public PeerTube v1 API instance (HTTPS)"
            setDefaultValue(DEFAULT_INSTANCE)
        }.also(screen::addPreference)
    }

    private fun parseJsonObject(raw: String): JSONObject =
        if (raw.isNotBlank() && raw.trimStart().startsWith("{")) {
            runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        } else {
            JSONObject()
        }

    private fun extractGenres(obj: JSONObject): String {
        val tags = mutableListOf<String>()
        val category = obj.optJSONObject("category")?.optString("label").orEmpty().trim()
        if (category.isNotBlank()) tags += category
        val arr = obj.optJSONArray("tags")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val t = arr.optString(i).trim()
                if (t.isNotBlank()) tags += t
            }
        }
        return tags.distinct().take(8).joinToString(", ")
    }

    private fun parseIsoDate(iso: String): Long {
        val text = iso.trim()
        if (text.isBlank()) return 0L
        for (pattern in listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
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

    companion object {
        private const val PAGE_SIZE = 24
        private const val DEFAULT_INSTANCE = "https://peertube.tv"
        private const val PREF_INSTANCE_URL = "pref_peertube_instance"
    }
}
