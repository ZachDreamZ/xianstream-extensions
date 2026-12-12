package app.xianstream.extension.all.m3uplaylist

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

/**
 * M3U / M3U8 Playlist extension for XianStream (libVersion 2.0).
 *
 * Parses one or more personal or open M3U/M3U8 playlists, grouping `#EXTINF`
 * entries by `group-title` into Donghua series with `tvg-logo` artwork and
 * streaming MP4/MKV/HLS entries directly into XianStream's Media3 engine.
 */
class M3uPlaylistSource : HttpSource(), ConfigurableSource, VideoSource {

    override val name: String = "M3U / M3U8 Playlists"
    override val lang: String = "all"
    override val supportsLatest: Boolean = true

    private val prefs by lazy { getSourcePreferences() }

    override val baseUrl: String
        get() = configuredPlaylistUrls().firstOrNull() ?: "https://localhost"

    @Volatile
    private var cachedEntries: List<PlaylistEntry> = emptyList()

    @Volatile
    private var cachedKey: String = ""

    @Volatile
    private var cachedAtMs: Long = 0L

    private fun configuredPlaylistUrls(): List<String> =
        prefs.getString(PREF_PLAYLIST_URLS, "")
            .orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .toList()

    private fun customHeaders(): Headers {
        val ua = prefs.getString(PREF_CUSTOM_UA, "").orEmpty().trim()
        return if (ua.isBlank()) {
            headers
        } else {
            headers.newBuilder().set("User-Agent", ua).build()
        }
    }

    override suspend fun getPopularManga(page: Int): MangasPage = loadCatalog(query = null, reverse = false)

    override suspend fun getLatestUpdates(page: Int): MangasPage = loadCatalog(query = null, reverse = true)

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = loadCatalog(query = query.trim().ifBlank { null }, reverse = false)

    private suspend fun loadCatalog(query: String?, reverse: Boolean): MangasPage = withContext(Dispatchers.IO) {
        val urls = configuredPlaylistUrls()
        if (urls.isEmpty()) {
            val hint = SManga.create().apply {
                url = "setup://m3u"
                title = "Configure M3U / M3U8 Playlist URLs in Extension Settings"
                description = "Paste one or more personal or open M3U/M3U8 playlist URLs (one per line)."
                status = SManga.UNKNOWN
            }
            return@withContext MangasPage(listOf(hint), hasNextPage = false)
        }

        val cacheKey = urls.joinToString("\n")
        val now = System.currentTimeMillis()
        val allEntries = if (cachedEntries.isNotEmpty() && cachedKey == cacheKey && now - cachedAtMs < CACHE_TTL_MS) {
            cachedEntries
        } else {
            val fresh = mutableListOf<PlaylistEntry>()
            for (playlistUrl in urls) {
                runCatching {
                    val req = Request.Builder().url(playlistUrl).headers(customHeaders()).build()
                    var text = ""
                    for (attempt in 0..2) {
                        if (attempt > 0) runCatching { Thread.sleep(attempt * 500L) }
                        val res = runCatching { client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string().orEmpty() else "" } }.getOrDefault("")
                        if (res.isNotBlank()) {
                            text = res
                            break
                        }
                    }
                    fresh.addAll(parseM3u(text))
                }
            }
            if (fresh.isNotEmpty()) {
                cachedEntries = fresh
                cachedKey = cacheKey
                cachedAtMs = now
            }
            fresh
        }

        val grouped = allEntries.groupBy { it.groupTitle }
        val series = grouped.entries
            .filter { (group, items) ->
                query == null ||
                    group.contains(query, ignoreCase = true) ||
                    items.any { it.title.contains(query, ignoreCase = true) }
            }
            .map { (group, items) ->
                SManga.create().apply {
                    url = "group://$group"
                    title = group
                    thumbnail_url = items.firstOrNull { !it.logo.isNullOrBlank() }?.logo
                    description = "${items.size} stream(s) in M3U playlist group."
                    genre = "M3U, Playlist, Video"
                    status = SManga.ONGOING
                }
            }
            .let { if (reverse) it.reversed() else it }

        MangasPage(series, hasNextPage = false)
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
        if (cachedEntries.isEmpty()) {
            loadCatalog(query = null, reverse = false)
        }
        val group = manga.url.removePrefix("group://")
        val items = cachedEntries.filter { it.groupTitle == group }

        val updatedManga = if (fetchDetails) {
            SManga.create().apply {
                url = manga.url
                title = group
                thumbnail_url = items.firstOrNull { !it.logo.isNullOrBlank() }?.logo ?: manga.thumbnail_url
                description = "${items.size} stream(s) in M3U playlist group."
                genre = "M3U, Playlist, Video"
                status = SManga.ONGOING
                initialized = true
            }
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters) {
            items.mapIndexed { idx, entry ->
                SChapter.create().apply {
                    url = entry.streamUrl
                    name = entry.title
                    chapter_number = (idx + 1).toFloat()
                    scanlator = "M3U Playlist"
                }
            }.reversed()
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
        val streamUrl = chapter.url.trim()
        if (streamUrl.isBlank()) return emptyList()
        val matched = cachedEntries.firstOrNull { it.streamUrl == streamUrl }
        val hdrBuilder = customHeaders().newBuilder()
        matched?.userAgent?.takeIf { it.isNotBlank() }?.let { hdrBuilder.set("User-Agent", it) }
        matched?.referrer?.takeIf { it.isNotBlank() }?.let { hdrBuilder.set("Referer", it) }
        val subs = matched?.subtitleUrl?.takeIf { it.isNotBlank() }
            ?.let { listOf(SubtitleTrack(url = it, lang = "Subtitles")) }
            ?: emptyList()
        val label = when {
            streamUrl.contains(".m3u8", ignoreCase = true) -> "HLS Playlist Stream"
            streamUrl.contains(".mpd", ignoreCase = true) -> "DASH Stream"
            streamUrl.contains(".mkv", ignoreCase = true) -> "MKV Direct"
            else -> "Direct Stream"
        }
        return listOf(
            Video(
                url = streamUrl,
                quality = label,
                videoUrl = streamUrl,
                headers = hdrBuilder.build(),
                subtitleTracks = subs,
            ),
        )
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val ctx = screen.context
        EditTextPreference(ctx).apply {
            key = PREF_PLAYLIST_URLS
            title = "M3U / M3U8 Playlist URLs (one per line)"
            summary = "Add one or more personal or open M3U/M3U8 playlist URLs"
        }.also(screen::addPreference)

        EditTextPreference(ctx).apply {
            key = PREF_CUSTOM_UA
            title = "Custom User-Agent (Optional)"
            summary = "Leave blank to use XianStream's default User-Agent"
        }.also(screen::addPreference)
    }

    private fun parseM3u(content: String): List<PlaylistEntry> {
        val results = mutableListOf<PlaylistEntry>()
        var pendingTitle = ""
        var pendingGroup = "General"
        var pendingLogo: String? = null
        var pendingUa: String? = null
        var pendingRef: String? = null
        var pendingSub: String? = null

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    pendingTitle = line.substringAfterLast(',', "Episode").trim()
                    pendingGroup = extractAttr(line, "group-title").ifBlank { "General" }
                    pendingLogo = extractAttr(line, "tvg-logo").ifBlank { null }
                    pendingSub = extractAttr(line, "sub-url").ifBlank { extractAttr(line, "subtitle-url").ifBlank { null } }
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val grp = line.substringAfter(':').trim()
                    if (grp.isNotBlank()) pendingGroup = grp
                }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substringAfter(':').trim()
                    when {
                        opt.startsWith("http-user-agent=", ignoreCase = true) ->
                            pendingUa = opt.substringAfter('=').trim()
                        opt.startsWith("http-referrer=", ignoreCase = true) ||
                            opt.startsWith("http-referer=", ignoreCase = true) ->
                            pendingRef = opt.substringAfter('=').trim()
                    }
                }
                !line.startsWith("#") -> {
                    if (line.startsWith("http://", ignoreCase = true) || line.startsWith("https://", ignoreCase = true)) {
                        results.add(
                            PlaylistEntry(
                                title = pendingTitle.ifBlank { line.substringAfterLast('/').substringBefore('?') },
                                groupTitle = pendingGroup,
                                logo = pendingLogo,
                                streamUrl = line,
                                userAgent = pendingUa,
                                referrer = pendingRef,
                                subtitleUrl = pendingSub,
                            ),
                        )
                    }
                    pendingTitle = ""
                    pendingGroup = "General"
                    pendingLogo = null
                    pendingUa = null
                    pendingRef = null
                    pendingSub = null
                }
            }
        }
        return results
    }

    private fun extractAttr(line: String, attr: String): String {
        val pattern = "\\b" + Regex.escape(attr) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')"
        val match = Regex(pattern, RegexOption.IGNORE_CASE).find(line) ?: return ""
        return match.groupValues[1].ifBlank { match.groupValues[2] }.trim()
    }

    private data class PlaylistEntry(
        val title: String,
        val groupTitle: String,
        val logo: String?,
        val streamUrl: String,
        val userAgent: String? = null,
        val referrer: String? = null,
        val subtitleUrl: String? = null,
    )

    companion object {
        private const val CACHE_TTL_MS = 5L * 60L * 1000L
        private const val PREF_PLAYLIST_URLS = "pref_m3u_playlist_urls"
        private const val PREF_CUSTOM_UA = "pref_m3u_custom_ua"
    }
}
