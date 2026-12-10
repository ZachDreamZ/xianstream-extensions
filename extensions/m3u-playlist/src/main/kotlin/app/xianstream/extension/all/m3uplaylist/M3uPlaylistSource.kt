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

        val allEntries = mutableListOf<PlaylistEntry>()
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
                allEntries.addAll(parseM3u(text))
            }
        }
        cachedEntries = allEntries

        val grouped = allEntries.groupBy { it.groupTitle }
        val series = grouped.entries
            .filter { query == null || it.key.contains(query, ignoreCase = true) }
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
                headers = customHeaders(),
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

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                pendingTitle = line.substringAfterLast(',', "Episode").trim()
                pendingGroup = extractAttr(line, "group-title").ifBlank { "General" }
                pendingLogo = extractAttr(line, "tvg-logo").ifBlank { null }
            } else if (!line.startsWith("#")) {
                if (line.startsWith("http://") || line.startsWith("https://")) {
                    results.add(
                        PlaylistEntry(
                            title = pendingTitle.ifBlank { line.substringAfterLast('/').substringBefore('?') },
                            groupTitle = pendingGroup,
                            logo = pendingLogo,
                            streamUrl = line,
                        ),
                    )
                }
                pendingTitle = ""
                pendingGroup = "General"
                pendingLogo = null
            }
        }
        return results
    }

    private fun extractAttr(line: String, attr: String): String {
        val marker = "$attr=\""
        val start = line.indexOf(marker, ignoreCase = true)
        if (start < 0) return ""
        val valueStart = start + marker.length
        val end = line.indexOf('"', valueStart)
        return if (end > valueStart) line.substring(valueStart, end).trim() else ""
    }

    private data class PlaylistEntry(
        val title: String,
        val groupTitle: String,
        val logo: String?,
        val streamUrl: String,
    )

    companion object {
        private const val PREF_PLAYLIST_URLS = "pref_m3u_playlist_urls"
        private const val PREF_CUSTOM_UA = "pref_m3u_custom_ua"
    }
}
