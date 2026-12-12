package app.xianstream.extension.all.plexdonghua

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

/**
 * Self-Hosted Plex Media Server Donghua extension for XianStream (libVersion 2.0).
 *
 * Connects to your personal Plex Media Server using `X-Plex-Token` and streams
 * episodes at original lossless quality directly from `/library/parts/...`.
 */
class PlexDonghuaSource : HttpSource(), ConfigurableSource, VideoSource {

    override val name: String = "Plex Donghua"
    override val lang: String = "all"
    override val supportsLatest: Boolean = true

    private val prefs by lazy { getSourcePreferences() }

    override val baseUrl: String
        get() = prefs.getString(PREF_SERVER_URL, DEFAULT_SERVER_URL)
            .orEmpty().trim().trimEnd('/').ifBlank { DEFAULT_SERVER_URL }

    private val plexToken: String
        get() = prefs.getString(PREF_PLEX_TOKEN, "").orEmpty().trim()

    private val sectionId: String
        get() = prefs.getString(PREF_SECTION_ID, "").orEmpty().trim()

    override suspend fun getPopularManga(page: Int): MangasPage = fetchShows(page = page, sort = "rating:desc", query = null)

    override suspend fun getLatestUpdates(page: Int): MangasPage = fetchShows(page = page, sort = "addedAt:desc", query = null)

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = fetchShows(page = page, sort = "titleSort:asc", query = query.trim().ifBlank { null })

    private suspend fun fetchShows(page: Int, sort: String, query: String?): MangasPage = withContext(Dispatchers.IO) {
        if (plexToken.isBlank()) {
            val hint = SManga.create().apply {
                url = "setup://plex"
                title = "Configure Plex Server URL & X-Plex-Token"
                description = "Open Extension Settings and enter your Plex Media Server URL and X-Plex-Token."
                status = SManga.UNKNOWN
            }
            return@withContext MangasPage(listOf(hint), hasNextPage = false)
        }

        val resolvedSection = sectionId.ifBlank { discoverFirstShowSection() }
        if (resolvedSection.isBlank()) {
            return@withContext MangasPage(emptyList(), hasNextPage = false)
        }

        val start = ((page - 1).coerceAtLeast(0)) * PAGE_SIZE
        val requestUrl = buildString {
            append("$baseUrl/library/sections/$resolvedSection/all?type=2&sort=")
            append(URLEncoder.encode(sort, "UTF-8"))
            append("&X-Plex-Container-Start=").append(start)
            append("&X-Plex-Container-Size=").append(PAGE_SIZE)
            if (!query.isNullOrBlank()) {
                append("&title=").append(URLEncoder.encode(query, "UTF-8"))
            }
        }

        val container = parseJsonObject(executePlex(requestUrl)).optJSONObject("MediaContainer")
        val totalSize = container?.optInt("totalSize", 0) ?: 0
        val metadata = container?.optJSONArray("Metadata")
        val shows = mutableListOf<SManga>()
        if (metadata != null) {
            for (i in 0 until metadata.length()) {
                val obj = metadata.optJSONObject(i) ?: continue
                val key = obj.optString("ratingKey")
                if (key.isBlank()) continue
                shows.add(parseShow(obj, key))
            }
        }
        MangasPage(shows, hasNextPage = start + shows.size < totalSize)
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
        val ratingKey = manga.url.removePrefix("/show/").trim()

        val updatedManga = if (fetchDetails) {
            val container = parseJsonObject(executePlex("$baseUrl/library/metadata/$ratingKey"))
                .optJSONObject("MediaContainer")
            val first = container?.optJSONArray("Metadata")?.optJSONObject(0)
            if (first != null) parseShow(first, ratingKey).apply { initialized = true } else manga
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters) {
            val container = parseJsonObject(executePlex("$baseUrl/library/metadata/$ratingKey/allLeaves"))
                .optJSONObject("MediaContainer")
            val leaves = container?.optJSONArray("Metadata")
            val eps = mutableListOf<SChapter>()
            if (leaves != null) {
                val seasons = mutableSetOf<Int>()
                for (i in 0 until leaves.length()) {
                    leaves.optJSONObject(i)?.let { seasons += it.optInt("parentIndex", 1) }
                }
                val multiSeason = seasons.size > 1
                for (i in 0 until leaves.length()) {
                    val ep = leaves.optJSONObject(i) ?: continue
                    val epKey = ep.optString("ratingKey")
                    if (epKey.isBlank()) continue
                    val season = ep.optInt("parentIndex", 1)
                    val epNum = ep.optInt("index", i + 1)
                    val epTitle = ep.optString("title", "Episode $epNum")
                    val addedAt = ep.optLong("addedAt", 0L) * 1000L
                    eps.add(
                        SChapter.create().apply {
                            url = epKey
                            name = "S${season.toString().padStart(2, '0')}E${epNum.toString().padStart(2, '0')} - $epTitle"
                            chapter_number = if (multiSeason) (i + 1).toFloat() else epNum.toFloat()
                            scanlator = "Plex Direct"
                            date_upload = addedAt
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
        val epKey = chapter.url.trim()
        if (epKey.isBlank()) return@withContext emptyList()

        val container = parseJsonObject(executePlex("$baseUrl/library/metadata/$epKey"))
            .optJSONObject("MediaContainer")
        val item = container?.optJSONArray("Metadata")?.optJSONObject(0)
            ?: return@withContext emptyList()

        val mediaArr = item.optJSONArray("Media") ?: return@withContext emptyList()
        val authHeaders = buildPlexHeaders()
        val videos = mutableListOf<Video>()

        for (i in 0 until mediaArr.length()) {
            val media = mediaArr.optJSONObject(i) ?: continue
            val resolution = media.optString("videoResolution", "Original")
            val mediaContainer = media.optString("container", "mp4")
            val parts = media.optJSONArray("Part") ?: continue
            for (j in 0 until parts.length()) {
                val part = parts.optJSONObject(j) ?: continue
                val partKey = part.optString("key")
                if (partKey.isBlank()) continue

                val subs = mutableListOf<SubtitleTrack>()
                val streams = part.optJSONArray("Stream")
                if (streams != null) {
                    for (k in 0 until streams.length()) {
                        val st = streams.optJSONObject(k) ?: continue
                        if (st.optInt("streamType") == 3) {
                            val subKey = st.optString("key")
                            if (subKey.isNotBlank()) {
                                val lang = st.optString("displayTitle", st.optString("language", "Sub"))
                                subs.add(SubtitleTrack(url = "$baseUrl$subKey?X-Plex-Token=$plexToken", lang = lang))
                            }
                        }
                    }
                }

                val resLabel = when {
                    resolution.all { it.isDigit() } && resolution.isNotEmpty() -> "${resolution}p"
                    resolution.equals("4k", ignoreCase = true) -> "4K"
                    else -> resolution.uppercase()
                }
                val streamUrl = "$baseUrl$partKey?X-Plex-Token=$plexToken"
                videos.add(
                    Video(
                        url = streamUrl,
                        quality = "$resLabel Direct ($mediaContainer)",
                        videoUrl = streamUrl,
                        headers = authHeaders,
                        subtitleTracks = subs,
                    ),
                )
            }
        }
        videos.sortedByDescending { v ->
            when {
                v.quality.startsWith("4K", ignoreCase = true) -> 2160
                else -> Regex("""(\d+)p""").find(v.quality)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            }
        }.distinctBy { it.videoUrl ?: it.url }
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val ctx = screen.context
        EditTextPreference(ctx).apply {
            key = PREF_SERVER_URL
            title = "Plex Server URL"
            summary = "Example: http://192.168.1.50:32400"
            setDefaultValue(DEFAULT_SERVER_URL)
        }.also(screen::addPreference)

        EditTextPreference(ctx).apply {
            key = PREF_PLEX_TOKEN
            title = "X-Plex-Token"
            summary = "Your personal Plex authentication token"
        }.also(screen::addPreference)

        EditTextPreference(ctx).apply {
            key = PREF_SECTION_ID
            title = "Library Section ID (Optional)"
            summary = "Leave blank to auto-select your first TV/Donghua library section"
        }.also(screen::addPreference)
    }

    private fun discoverFirstShowSection(): String = runCatching {
        val container = parseJsonObject(executePlex("$baseUrl/library/sections"))
            .optJSONObject("MediaContainer")
        val dirs = container?.optJSONArray("Directory") ?: return@runCatching ""
        for (i in 0 until dirs.length()) {
            val d = dirs.optJSONObject(i) ?: continue
            if (d.optString("type") == "show") {
                return@runCatching d.optString("key")
            }
        }
        ""
    }.getOrDefault("")

    private fun parseJsonObject(raw: String): JSONObject =
        if (raw.isNotBlank() && raw.trimStart().startsWith("{")) {
            runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        } else {
            JSONObject()
        }

    private fun parseShow(obj: JSONObject, ratingKey: String): SManga {
        val thumb = obj.optString("thumb")
        val genreArr = obj.optJSONArray("Genre")
        val genres = buildList {
            if (genreArr != null) {
                for (i in 0 until genreArr.length()) {
                    val tag = genreArr.optJSONObject(i)?.optString("tag").orEmpty().trim()
                    if (tag.isNotBlank()) add(tag)
                }
            }
        }
        return SManga.create().apply {
            url = "/show/$ratingKey"
            title = obj.optString("title", "Untitled Donghua")
            description = obj.optString("summary", "")
            author = obj.optString("studio", "Plex Library")
            genre = genres.distinct().joinToString(", ").ifBlank { "Donghua, Plex" }
            status = SManga.ONGOING
            thumbnail_url = if (thumb.isNotBlank()) "$baseUrl$thumb?X-Plex-Token=$plexToken" else null
        }
    }

    private fun buildPlexHeaders(): Headers = Headers.Builder()
        .add("Accept", "application/json")
        .add("X-Plex-Token", plexToken)
        .add("X-Plex-Product", "XianStream")
        .build()

    private fun executePlex(url: String): String = executeResilient(url, buildPlexHeaders())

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
        private const val PAGE_SIZE = 40
        private const val DEFAULT_SERVER_URL = "http://192.168.1.100:32400"
        private const val PREF_SERVER_URL = "pref_plex_server_url"
        private const val PREF_PLEX_TOKEN = "pref_plex_token"
        private const val PREF_SECTION_ID = "pref_plex_section_id"
    }
}
