package app.xianstream.extension.all.jellyfinemby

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
import okhttp3.Headers
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Self-Hosted Jellyfin / Emby Donghua extension for XianStream (libVersion 2.0).
 *
 * Streams your personal Jellyfin/Emby series at original lossless quality (`static=true`)
 * with HLS master fallback and external `.srt`/`.ass`/`.vtt` subtitle tracks.
 */
class JellyfinEmbySource : HttpSource(), ConfigurableSource, VideoSource {

    override val name: String = "Jellyfin & Emby"
    override val lang: String = "all"
    override val supportsLatest: Boolean = true

    private val prefs by lazy { getSourcePreferences() }

    override val baseUrl: String
        get() = prefs.getString(PREF_SERVER_URL, DEFAULT_SERVER_URL)
            .orEmpty().trim().trimEnd('/').ifBlank { DEFAULT_SERVER_URL }

    private val apiKey: String
        get() = prefs.getString(PREF_API_KEY, "").orEmpty().trim()

    private val userId: String
        get() = prefs.getString(PREF_USER_ID, "").orEmpty().trim()

    private val parentId: String
        get() = prefs.getString(PREF_PARENT_ID, "").orEmpty().trim()

    override suspend fun getPopularManga(page: Int): MangasPage = fetchSeriesPage(
        page = page,
        sortBy = "CommunityRating,SortName",
        searchTerm = null,
    )

    override suspend fun getLatestUpdates(page: Int): MangasPage = fetchSeriesPage(
        page = page,
        sortBy = "DateCreated,SortName",
        searchTerm = null,
    )

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = fetchSeriesPage(
        page = page,
        sortBy = "SortName",
        searchTerm = query.trim().ifBlank { null },
    )

    private suspend fun fetchSeriesPage(
        page: Int,
        sortBy: String,
        searchTerm: String?,
    ): MangasPage = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || userId.isBlank()) {
            val hint = SManga.create().apply {
                url = "setup://jellyfin"
                title = "Configure Jellyfin/Emby Server URL, API Key & User ID"
                description = "Open Extension Settings to enter your self-hosted Jellyfin or Emby server details."
                status = SManga.UNKNOWN
            }
            return@withContext MangasPage(listOf(hint), hasNextPage = false)
        }

        val startIndex = (page - 1) * PAGE_SIZE
        val sb = StringBuilder("$baseUrl/Users/$userId/Items?IncludeItemTypes=Series&Recursive=true")
            .append("&SortBy=").append(URLEncoder.encode(sortBy, "UTF-8"))
            .append("&SortOrder=Descending")
            .append("&StartIndex=").append(startIndex)
            .append("&Limit=").append(PAGE_SIZE)
            .append("&Fields=Overview,Genres,ProductionYear")
        if (parentId.isNotBlank()) {
            sb.append("&ParentId=").append(URLEncoder.encode(parentId, "UTF-8"))
        }
        if (!searchTerm.isNullOrBlank()) {
            sb.append("&searchTerm=").append(URLEncoder.encode(searchTerm, "UTF-8"))
        }

        val root = parseJsonObject(executeAuthed(sb.toString()))
        val items = root.optJSONArray("Items")
        val total = root.optInt("TotalRecordCount", 0)
        val result = mutableListOf<SManga>()
        if (items != null) {
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val id = obj.optString("Id")
                if (id.isBlank()) continue
                result.add(parseSeries(obj, id))
            }
        }
        MangasPage(result, hasNextPage = startIndex + result.size < total)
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
        val seriesId = manga.url.removePrefix("/series/").trim()

        val updatedManga = if (fetchDetails) {
            val detailJson = parseJsonObject(
                executeAuthed("$baseUrl/Users/$userId/Items/$seriesId"),
            )
            parseSeries(detailJson, seriesId).apply { initialized = true }
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters) {
            val epUrl = "$baseUrl/Shows/$seriesId/Episodes?userId=$userId&Fields=Overview,MediaSources,DateCreated,PremiereDate"
            val epRoot = parseJsonObject(executeAuthed(epUrl))
            val items = epRoot.optJSONArray("Items")
            val eps = mutableListOf<SChapter>()
            if (items != null) {
                val seasons = mutableSetOf<Int>()
                for (i in 0 until items.length()) {
                    items.optJSONObject(i)?.let { seasons += it.optInt("ParentIndexNumber", 1) }
                }
                val multiSeason = seasons.size > 1
                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    val epId = obj.optString("Id")
                    if (epId.isBlank()) continue
                    val season = obj.optInt("ParentIndexNumber", 1)
                    val epNum = obj.optInt("IndexNumber", i + 1)
                    val epTitle = obj.optString("Name", "Episode $epNum")
                    val dateRaw = obj.optString("PremiereDate").ifBlank { obj.optString("DateCreated") }
                    eps.add(
                        SChapter.create().apply {
                            url = epId
                            name = "S${season.toString().padStart(2, '0')}E${epNum.toString().padStart(2, '0')} - $epTitle"
                            chapter_number = if (multiSeason) (i + 1).toFloat() else epNum.toFloat()
                            scanlator = "Jellyfin Direct"
                            date_upload = parseIsoDate(dateRaw)
                        },
                    )
                }
            }
            eps.reversed()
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
        val itemId = chapter.url.trim()
        if (itemId.isBlank()) return@withContext emptyList()

        val authHeaders = buildAuthHeaders()
        val videos = mutableListOf<Video>()
        runCatching {
            val info = parseJsonObject(executeAuthed("$baseUrl/Items/$itemId/PlaybackInfo?UserId=$userId"))
            val sources = info.optJSONArray("MediaSources")
            if (sources != null && sources.length() > 0) {
                for (sIdx in 0 until sources.length()) {
                    val src = sources.optJSONObject(sIdx) ?: continue
                    val container = src.optString("Container", "mkv").ifBlank { "mkv" }
                    val sourceId = src.optString("Id", itemId).ifBlank { itemId }
                    val sourceName = src.optString("Name").trim()
                    val subtitles = mutableListOf<SubtitleTrack>()
                    val mediaStreams = src.optJSONArray("MediaStreams")
                    if (mediaStreams != null) {
                        for (i in 0 until mediaStreams.length()) {
                            val ms = mediaStreams.optJSONObject(i) ?: continue
                            if (ms.optString("Type") != "Subtitle") continue
                            val codec = ms.optString("Codec", "vtt").lowercase()
                            val isExternal = ms.optBoolean("IsExternal", false)
                            val isTextCodec = codec in setOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt")
                            if (!isExternal && !isTextCodec) continue
                            val idx = ms.optInt("Index", -1)
                            val lang = ms.optString("DisplayTitle", ms.optString("Language", "Sub"))
                            val ext = when (codec) {
                                "subrip", "srt" -> "srt"
                                "ass" -> "ass"
                                "ssa" -> "ssa"
                                else -> "vtt"
                            }
                            if (idx >= 0) {
                                val subUrl = "$baseUrl/Videos/$itemId/$sourceId/Subtitles/$idx/0/Stream.$ext?api_key=$apiKey"
                                subtitles.add(SubtitleTrack(url = subUrl, lang = lang))
                            }
                        }
                    }
                    val tag = if (sources.length() > 1 && sourceName.isNotBlank()) " · $sourceName" else ""
                    val directUrl = "$baseUrl/Videos/$itemId/stream.$container?static=true&MediaSourceId=$sourceId&api_key=$apiKey"
                    val hlsUrl = "$baseUrl/Videos/$itemId/master.m3u8?api_key=$apiKey&MediaSourceId=$sourceId"
                    videos.add(
                        Video(
                            url = directUrl,
                            quality = "Original Lossless ($container)$tag",
                            videoUrl = directUrl,
                            headers = authHeaders,
                            subtitleTracks = subtitles,
                        ),
                    )
                    videos.add(
                        Video(
                            url = hlsUrl,
                            quality = "HLS Adaptive$tag",
                            videoUrl = hlsUrl,
                            headers = authHeaders,
                            subtitleTracks = subtitles,
                        ),
                    )
                }
            }
        }

        if (videos.isNotEmpty()) {
            return@withContext videos.distinctBy { it.videoUrl ?: it.url }
        }

        val directUrl = "$baseUrl/Videos/$itemId/stream.mkv?static=true&api_key=$apiKey"
        val hlsUrl = "$baseUrl/Videos/$itemId/master.m3u8?api_key=$apiKey&MediaSourceId=$itemId"
        listOf(
            Video(url = directUrl, quality = "Original Lossless (mkv)", videoUrl = directUrl, headers = authHeaders),
            Video(url = hlsUrl, quality = "HLS Adaptive", videoUrl = hlsUrl, headers = authHeaders),
        )
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val ctx = screen.context
        EditTextPreference(ctx).apply {
            key = PREF_SERVER_URL
            title = "Server URL"
            summary = "Example: http://192.168.1.50:8096"
            setDefaultValue(DEFAULT_SERVER_URL)
        }.also(screen::addPreference)

        EditTextPreference(ctx).apply {
            key = PREF_API_KEY
            title = "API Key"
            summary = "Generate under Jellyfin/Emby Dashboard → API Keys"
        }.also(screen::addPreference)

        EditTextPreference(ctx).apply {
            key = PREF_USER_ID
            title = "User ID"
            summary = "Your Jellyfin/Emby User GUID"
        }.also(screen::addPreference)

        EditTextPreference(ctx).apply {
            key = PREF_PARENT_ID
            title = "Donghua Library Parent ID (Optional)"
            summary = "Leave blank to list all Series libraries"
        }.also(screen::addPreference)
    }

    private fun parseSeries(obj: JSONObject, id: String): SManga {
        val genresArr = obj.optJSONArray("Genres")
        val genres = buildList {
            if (genresArr != null) {
                for (j in 0 until genresArr.length()) {
                    val g = genresArr.optString(j)
                    if (g.isNotBlank()) add(g)
                }
            }
        }
        return SManga.create().apply {
            url = "/series/$id"
            title = obj.optString("Name", "Untitled Donghua")
            description = obj.optString("Overview", "")
            genre = genres.joinToString(", ").ifBlank { "Donghua" }
            thumbnail_url = "$baseUrl/Items/$id/Images/Primary?api_key=$apiKey"
            status = if (obj.optString("Status").equals("Ended", ignoreCase = true)) {
                SManga.COMPLETED
            } else {
                SManga.ONGOING
            }
        }
    }

    private fun parseJsonObject(raw: String): JSONObject =
        if (raw.isNotBlank() && raw.trimStart().startsWith("{")) {
            runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        } else {
            JSONObject()
        }

    private fun parseIsoDate(raw: String): Long {
        val text = raw.trim()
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

    private fun buildAuthHeaders(): Headers = Headers.Builder()
        .add("X-Emby-Token", apiKey)
        .add("Accept", "application/json")
        .build()

    private fun executeAuthed(url: String): String = executeResilient(url, buildAuthHeaders())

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
        private const val PAGE_SIZE = 30
        private const val DEFAULT_SERVER_URL = "http://192.168.1.100:8096"
        private const val PREF_SERVER_URL = "pref_jf_server_url"
        private const val PREF_API_KEY = "pref_jf_api_key"
        private const val PREF_USER_ID = "pref_jf_user_id"
        private const val PREF_PARENT_ID = "pref_jf_parent_id"
    }
}
