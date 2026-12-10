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
            val root = JSONObject(executeText(searchUrl)).optJSONObject("response")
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
                            author = doc.optString("creator", "Internet Archive")
                            description = doc.optString("description", "")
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
        val root = JSONObject(executeText("$baseUrl/metadata/$identifier"))
        val meta = root.optJSONObject("metadata")
        val files = root.optJSONArray("files")

        val updatedManga = if (fetchDetails && meta != null) {
            SManga.create().apply {
                url = manga.url
                title = meta.optString("title", manga.title)
                author = meta.optString("creator", "Internet Archive")
                description = meta.optString("description", manga.description ?: "")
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
            videoNames.sorted().mapIndexed { idx, fname ->
                val encoded = URLEncoder.encode(fname, "UTF-8").replace("+", "%20")
                val stem = fname.substringBeforeLast('.').lowercase()
                val matchedSub = subNames.firstOrNull { it.substringBeforeLast('.').lowercase() == stem }
                val videoUrl = "$baseUrl/download/$identifier/$encoded"
                val subUrl = matchedSub?.let {
                    "$baseUrl/download/$identifier/${URLEncoder.encode(it, "UTF-8").replace("+", "%20")}"
                }.orEmpty()
                SChapter.create().apply {
                    url = if (subUrl.isBlank()) videoUrl else "$videoUrl||$subUrl"
                    name = fname.substringBeforeLast('.')
                    chapter_number = (idx + 1).toFloat()
                    scanlator = "Archive.org Direct"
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
        val videoUrl = parts.firstOrNull().orEmpty().trim()
        val subUrl = parts.getOrNull(1)?.trim().orEmpty()
        if (videoUrl.isBlank()) return emptyList()

        val subs = if (subUrl.isNotBlank()) listOf(SubtitleTrack(subUrl, "Subtitles")) else emptyList()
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

    private fun executeText(url: String): String {
        val req = Request.Builder().url(url).headers(headers).build()
        return client.newCall(req).execute().use { it.body?.string().orEmpty() }
    }

    companion object {
        private const val PAGE_SIZE = 24
        private const val PREF_QUERY_FILTER = "pref_ia_query_filter"
        private const val DEFAULT_FILTER = "mediatype:movies AND (subject:animation OR subject:anime OR subject:donghua)"
    }
}
