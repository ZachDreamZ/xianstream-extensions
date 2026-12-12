package app.xianstream.extension.all.webdavnas

import android.util.Base64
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
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URI
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * WebDAV / NAS Direct Library extension for XianStream (libVersion 2.0).
 *
 * Browses personal WebDAV folders (Nextcloud, Synology, QNAP, rclone serve webdav)
 * via PROPFIND (Depth: 1), grouping subdirectories into Donghua series and resolving
 * direct MP4/MKV/WebM/HLS files with matching sidecar .srt/.ass/.vtt subtitles.
 */
class WebDavNasSource : HttpSource(), ConfigurableSource, VideoSource {

    override val name: String = "WebDAV & NAS Direct"
    override val lang: String = "all"
    override val supportsLatest: Boolean = true

    private val prefs by lazy { getSourcePreferences() }

    override val baseUrl: String
        get() = prefs.getString(PREF_WEBDAV_URL, DEFAULT_WEBDAV_URL)
            .orEmpty().trim().trimEnd('/').ifBlank { DEFAULT_WEBDAV_URL }

    private val username: String
        get() = prefs.getString(PREF_USERNAME, "").orEmpty().trim()

    private val password: String
        get() = prefs.getString(PREF_PASSWORD, "").orEmpty()

    override suspend fun getPopularManga(page: Int): MangasPage = listSeries(query = null, reverse = false)

    override suspend fun getLatestUpdates(page: Int): MangasPage = listSeries(query = null, reverse = true)

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = listSeries(query = query.trim().ifBlank { null }, reverse = false)

    private suspend fun listSeries(query: String?, reverse: Boolean): MangasPage = withContext(Dispatchers.IO) {
        if (prefs.getString(PREF_WEBDAV_URL, "").isNullOrBlank()) {
            val hint = SManga.create().apply {
                url = "setup://webdav"
                title = "Configure WebDAV / NAS URL in Extension Settings"
                description = "Enter your personal WebDAV folder URL (e.g., https://nas.local/remote.php/dav/files/user/Donghua)."
                status = SManga.UNKNOWN
            }
            return@withContext MangasPage(listOf(hint), hasNextPage = false)
        }

        val entries = propfind("$baseUrl/")
        val rootPath = runCatching { URI(baseUrl).path.trimEnd('/') }.getOrDefault("")
        val folders = entries
            .filter { it.isCollection && it.href.trimEnd('/') != rootPath }
            .filter { query == null || it.displayName.contains(query, ignoreCase = true) }
            .let { if (reverse) it.reversed() else it }

        val mangas = folders.map { folder ->
            SManga.create().apply {
                url = resolveHref(baseUrl, folder.href)
                title = folder.displayName
                author = "Personal NAS / WebDAV"
                genre = "Donghua, WebDAV, Lossless"
                status = SManga.ONGOING
            }
        }.toMutableList()

        val rootVideos = entries.filter { !it.isCollection && hasExt(it.displayName, VIDEO_EXTS) }
        val rootTitle = rootPath.substringAfterLast('/').ifBlank { "Root Library" }
        if (rootVideos.isNotEmpty() && (query == null || rootTitle.contains(query, ignoreCase = true))) {
            mangas.add(
                0,
                SManga.create().apply {
                    url = "$baseUrl/"
                    title = rootTitle
                    author = "Personal NAS / WebDAV"
                    description = "Direct WebDAV folder with ${rootVideos.size} video file(s)."
                    genre = "Donghua, WebDAV, Lossless"
                    status = SManga.ONGOING
                },
            )
        }
        MangasPage(mangas, hasNextPage = false)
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

        val folderUrl = manga.url.trimEnd('/') + "/"
        val entries = propfind(folderUrl)
        val files = entries.filter { !it.isCollection }

        val cover = files.firstOrNull { f ->
            val lower = f.displayName.lowercase()
            lower in setOf(
                "poster.jpg", "poster.png", "poster.webp",
                "cover.jpg", "cover.png", "cover.webp",
                "folder.jpg", "folder.png", "thumb.jpg",
            )
        }

        val subFiles = files.filter { hasExt(it.displayName, SUB_EXTS) }

        val videoFiles = files
            .filter { hasExt(it.displayName, VIDEO_EXTS) }
            .sortedBy { naturalSortKey(it.displayName) }

        val updatedManga = if (fetchDetails) {
            SManga.create().apply {
                url = manga.url
                title = manga.title
                thumbnail_url = cover?.let { resolveHref(folderUrl, it.href) } ?: manga.thumbnail_url
                description = "WebDAV folder containing ${videoFiles.size} playable video file(s)."
                genre = "Donghua, WebDAV, Lossless"
                status = SManga.ONGOING
                initialized = true
            }
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters) {
            videoFiles.mapIndexed { idx, file ->
                val videoUrl = resolveHref(folderUrl, file.href)
                val vStem = stemOf(file.displayName)
                val matchedSubs = subFiles
                    .filter { sub ->
                        val sStem = stemOf(sub.displayName)
                        sStem == vStem || sStem.startsWith("$vStem.")
                    }
                    .joinToString("|") { resolveHref(folderUrl, it.href) }
                SChapter.create().apply {
                    url = if (matchedSubs.isBlank()) videoUrl else "$videoUrl||$matchedSubs"
                    name = file.displayName.substringBeforeLast('.')
                    chapter_number = (idx + 1).toFloat()
                    scanlator = "WebDAV Lossless"
                    date_upload = file.lastModifiedMs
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
        val parts = chapter.url.split("||")
        val streamUrl = parts.firstOrNull().orEmpty().trim()
        if (streamUrl.isBlank()) return emptyList()

        val subs = parts.getOrNull(1)
            .orEmpty()
            .split("|")
            .filter { it.isNotBlank() }
            .mapIndexed { i, subUrl ->
                SubtitleTrack(url = subUrl, lang = inferSubtitleLabel(subUrl, i))
            }

        val ext = streamUrl.substringAfterLast('.', "video").substringBefore('?').uppercase()
        return listOf(
            Video(
                url = streamUrl,
                quality = "Original Lossless ($ext)",
                videoUrl = streamUrl,
                headers = buildAuthHeaders(),
                subtitleTracks = subs,
            ),
        )
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val ctx = screen.context
        EditTextPreference(ctx).apply {
            key = PREF_WEBDAV_URL
            title = "WebDAV Root Folder URL"
            summary = "Example: https://nas.local/remote.php/dav/files/user/Donghua"
            setDefaultValue(DEFAULT_WEBDAV_URL)
        }.also(screen::addPreference)

        EditTextPreference(ctx).apply {
            key = PREF_USERNAME
            title = "Username (Optional)"
            summary = "WebDAV HTTP Basic Auth username"
        }.also(screen::addPreference)

        EditTextPreference(ctx).apply {
            key = PREF_PASSWORD
            title = "Password / App Token (Optional)"
            summary = "Stored locally on-device only (never backed up)"
        }.also(screen::addPreference)
    }

    private fun buildAuthHeaders(): Headers {
        val builder = Headers.Builder().add("Accept", "*/*")
        if (username.isNotBlank()) {
            val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            builder.add("Authorization", "Basic $token")
        }
        return builder.build()
    }

    private fun propfind(url: String): List<DavEntry> {
        val body = PROPFIND_XML.toRequestBody("application/xml; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(url)
            .headers(buildAuthHeaders())
            .header("Depth", "1")
            .method("PROPFIND", body)
            .build()
        var xml = ""
        for (attempt in 0..2) {
            if (attempt > 0) runCatching { Thread.sleep(attempt * 500L) }
            val result = runCatching { client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string().orEmpty() else "" } }.getOrDefault("")
            if (result.isNotBlank()) {
                xml = result
                break
            }
        }
        return parseMultiStatus(xml)
    }

    private fun parseMultiStatus(xml: String): List<DavEntry> {
        if (xml.isBlank()) return emptyList()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        val entries = mutableListOf<DavEntry>()
        var inResp = false
        var href = ""
        var displayName = ""
        var isCollection = false
        var lastModifiedMs = 0L

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.substringAfter(':').lowercase()
                    when (tag) {
                        "response" -> {
                            inResp = true
                            href = ""
                            displayName = ""
                            isCollection = false
                            lastModifiedMs = 0L
                        }
                        "href" -> if (inResp) href = parser.nextText().trim()
                        "displayname" -> if (inResp) displayName = parser.nextText().trim()
                        "collection" -> if (inResp) isCollection = true
                        "getlastmodified" -> if (inResp) lastModifiedMs = parseHttpDate(parser.nextText().trim())
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.substringAfter(':').lowercase() == "response" && inResp) {
                        if (href.isNotBlank()) {
                            val fallbackName = URLDecoder.decode(
                                href.trimEnd('/').substringAfterLast('/'),
                                "UTF-8",
                            )
                            entries.add(
                                DavEntry(
                                    href = href,
                                    displayName = displayName.ifBlank { fallbackName },
                                    isCollection = isCollection || href.endsWith("/"),
                                    lastModifiedMs = lastModifiedMs,
                                ),
                            )
                        }
                        inResp = false
                    }
                }
            }
            event = parser.next()
        }
        return entries
    }

    private fun resolveHref(base: String, href: String): String {
        val safeHref = href.replace(" ", "%20")
        if (safeHref.startsWith("http://") || safeHref.startsWith("https://")) return safeHref
        return runCatching {
            URI(base.replace(" ", "%20")).resolve(safeHref).toString()
        }.getOrDefault(safeHref)
    }

    private fun naturalSortKey(input: String): String =
        Regex("""\d+""").replace(input.lowercase()) { m -> m.value.padStart(10, '0') }

    private fun inferSubtitleLabel(subUrl: String, index: Int): String {
        val fileName = runCatching {
            URLDecoder.decode(subUrl.substringAfterLast('/').substringBefore('?'), "UTF-8")
        }.getOrDefault(subUrl.substringAfterLast('/'))
        val ext = fileName.substringAfterLast('.', "").uppercase()
        val withoutExt = fileName.substringBeforeLast('.')
        val langTag = withoutExt.substringAfterLast('.', "").takeIf { it.length in 2..8 && it != withoutExt }
        return when {
            langTag != null && ext.isNotBlank() -> "${langTag.uppercase()} ($ext)"
            ext.isNotBlank() -> "Sidecar ${index + 1} ($ext)"
            else -> "Sidecar Sub ${index + 1}"
        }
    }

    private fun parseHttpDate(raw: String): Long = runCatching {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }.parse(raw)?.time ?: 0L
    }.getOrDefault(0L)

    private fun hasExt(name: String, exts: Set<String>): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in exts
    }

    private fun stemOf(name: String): String = name.substringBeforeLast('.').lowercase()

    private data class DavEntry(val href: String, val displayName: String, val isCollection: Boolean, val lastModifiedMs: Long = 0L)

    companion object {
        private const val DEFAULT_WEBDAV_URL = "https://localhost/dav/donghua"
        private const val PREF_WEBDAV_URL = "pref_webdav_url"
        private const val PREF_USERNAME = "pref_webdav_user"
        private const val PREF_PASSWORD = "pref_webdav_pass"
        private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "m3u8", "ts", "mov", "m4v")
        private val SUB_EXTS = setOf("srt", "ass", "ssa", "vtt")
        private const val PROPFIND_XML =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:displayname/><d:resourcetype/><d:getlastmodified/></d:prop></d:propfind>"
    }
}
