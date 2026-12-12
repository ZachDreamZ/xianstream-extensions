package app.xianstream.extension.all.internetarchive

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
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Internet Archive Open Animation extension for XianStream (libVersion 2.0).
 *
 * Queries archive.org's official Advanced Search & Metadata JSON APIs to browse
 * and stream Creative Commons and public-domain animation collections in original MP4/MKV.
 */
class InternetArchiveSource : HttpSource(), ConfigurableSource, VideoSource {

    override val name: String = "Internet Archive Animation"
    override val baseUrl: String = "https://archive.org"
    override val lang: String = "all"
    override val supportsLatest: Boolean = true

    private val prefs by lazy { getSourcePreferences() }

    private val defaultSubjectFilter: String
        get() = prefs.getString(PREF_QUERY_FILTER, DEFAULT_FILTER)
            .orEmpty().trim().ifBlank { DEFAULT_FILTER }

    override suspend fun getPopularManga(page: Int): MangasPage =
        searchArchive(query = defaultSubjectFilter, sort = "downloads desc", page = page)

    override suspend fun getLatestUpdates(page: Int): MangasPage =
        searchArchive(query = defaultSubjectFilter, sort = "addeddate desc", page = page)

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage {
        val combined = if (query.isBlank()) {
            defaultSubjectFilter
        } else {
            "mediatype:movies AND ($query)"
        }
        return searchArchive(query = combined, sort = "downloads desc", page = page)
    }

    private suspend fun searchArchive(query: String, sort: String, page: Int): MangasPage =
        withContext(Dispatchers.IO) {
            val searchUrl = "$baseUrl/advancedsearch.php?q=${URLEncoder.encode(query, "UTF-8")}" +
                "&fl[]=identifier&fl[]=title&fl[]=description&fl[]=creator" +
                "&sort[]=${URLEncoder.encode(sort, "UTF-8")}" +
                "&rows=$PAGE_SIZE&page=$page&output=json"
            val root = parseJsonObject(executeText(searchUrl)).optJSONObject("response")
            val docs = root?.optJSONArray("docs")
            val numFound = root?.optInt("numFound", 0) ?: 0

            val list = mutableListOf<SManga>()
            if (docs != null) {
                for (i in 0 until docs.length()) {
                    val doc = docs.optJSONObject(i) ?: continue
                    val id = doc.optString("identifier")
                    if (id.isBlank()) continue
                    list.add(
                        SManga.create().apply {
                            url = "/details/$id"
                            title = doc.optString("title", id)
                            author = jsonText(doc, "creator").ifBlank { "Internet Archive" }
                            description = stripHtml(jsonText(doc, "description"))
                            thumbnail_url = "$baseUrl/services/img/$id"
                            genre = "Open Animation, Public Domain"
                            status = SManga.COMPLETED
                        },
                    )
                }
            }
            MangasPage(list, hasNextPage = page * PAGE_SIZE < numFound)
        }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = withContext(Dispatchers.IO) {
        val identifier = manga.url.removePrefix("/details/").trim()
        val root = parseJsonObject(executeText("$baseUrl/metadata/$identifier"))
        val meta = root.optJSONObject("metadata")
        val files = root.optJSONArray("files")

        val updatedManga = if (fetchDetails && meta != null) {
            SManga.create().apply {
                url = manga.url
                title = meta.optString("title", manga.title)
                author = jsonText(meta, "creator").ifBlank { "Internet Archive" }
                description = stripHtml(jsonText(meta, "description")).ifBlank { manga.description.orEmpty() }
                thumbnail_url = "$baseUrl/services/img/$identifier"
                genre = "Open Animation, Internet Archive"
                status = SManga.COMPLETED
                initialized = true
            }
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters && files != null) {
            val videoNames = mutableListOf<String>()
            val subNames = mutableListOf<String>()
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val fname = f.optString("name")
                val lower = fname.lowercase()
                when {
                    lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm") -> videoNames.add(fname)
                    lower.endsWith(".vtt") || lower.endsWith(".srt") || lower.endsWith(".ass") -> subNames.add(fname)
                }
            }
            val sortedVideos = videoNames.distinct().sortedWith(
                compareBy<String> { naturalSortKey(it) },
            )
            sortedVideos.mapIndexed { idx, fname ->
                val encoded = encodePath(fname)
                val stem = fname.substringBeforeLast('.').lowercase()
                val matchedSubs = subNames.filter {
                    val subStem = it.substringBeforeLast('.').lowercase()
                    subStem == stem || subStem.startsWith("$stem.")
                }.ifEmpty { subNames.take(4) }
                val videoUrl = "$baseUrl/download/$identifier/$encoded"
                val subUrls = matchedSubs.joinToString(";;") { sub ->
                    "$baseUrl/download/$identifier/${encodePath(sub)}"
                }
                SChapter.create().apply {
                    url = if (subUrls.isBlank()) videoUrl else "$videoUrl||$subUrls"
                    name = fname.substringBeforeLast('.')
                    chapter_number = (idx + 1).toFloat()
                    scanlator = "Archive.org Direct"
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
        val videoUrl = parts.firstOrNull().orEmpty().trim()
        val subUrl = parts.getOrNull(1)?.trim().orEmpty()
        if (videoUrl.isBlank()) return emptyList()

        val subs = subUrl.split(";;")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .mapIndexed { idx, url ->
                val rawLabel = url.substringAfterLast('/').substringBeforeLast('.')
                val label = runCatching { URLDecoder.decode(rawLabel, "UTF-8") }.getOrDefault(rawLabel).ifBlank { "Subtitle ${idx + 1}" }
                SubtitleTrack(url, label)
            }
        val ext = videoUrl.substringAfterLast('.', "MP4").uppercase()
        return listOf(
            Video(
                url = videoUrl,
                quality = "Archive.org Original ($ext)",
                videoUrl = videoUrl,
                headers = headers,
                subtitleTracks = subs,
            ),
        )
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        EditTextPreference(screen.context).apply {
            key = PREF_QUERY_FILTER
            title = "Default Archive.org Collection Query"
            summary = "Customize the Archive.org Lucene query for Browse"
            setDefaultValue(DEFAULT_FILTER)
        }.also(screen::addPreference)
    }

    private fun parseJsonObject(raw: String): JSONObject =
        if (raw.isNotBlank() && raw.trimStart().startsWith("{")) {
            runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        } else {
            JSONObject()
        }

    private fun jsonText(obj: JSONObject, key: String): String {
        val arr = obj.optJSONArray(key)
        if (arr != null) {
            return (0 until arr.length())
                .mapNotNull { i -> arr.optString(i).trim().ifBlank { null } }
                .joinToString(", ")
        }
        return obj.optString(key, "").trim()
    }

    private fun stripHtml(raw: String): String =
        raw.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]+>"""), " ")
            .replace(Regex("""[ \t]+"""), " ")
            .trim()

    private fun encodePath(path: String): String =
        path.split('/').joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }

    private fun naturalSortKey(input: String): String =
        Regex("""\d+""").replace(input.lowercase()) { m ->
            m.value.padStart(10, '0')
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
        private const val PREF_QUERY_FILTER = "pref_ia_query_filter"
        private const val DEFAULT_FILTER = "mediatype:movies AND (subject:animation OR subject:anime OR subject:donghua)"
    }
}
