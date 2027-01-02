package app.xianstream.extension.common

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
import java.net.URLEncoder

/**
 * Shared WordPress "animestream" source used by Anime4i, DonghuaStream,
 * Lucifer Donghua, and Mister Donghua. Series pages expose an episode list
 * (`.eplister`) and every episode embeds a Dailymotion player. Playback is
 * resolved from Dailymotion's public player metadata endpoint.
 */
abstract class AnimestreamSource : HttpSource(), VideoSource {

    override val lang: String = "en"
    override val supportsLatest: Boolean = true
    protected open val rootSeriesCards: Boolean = false

    override suspend fun getPopularManga(page: Int): MangasPage = withContext(Dispatchers.IO) {
        val path = if (page <= 1) "$baseUrl/anime/" else "$baseUrl/anime/page/$page/"
        listing("$path?status=&type=&order=popular")
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage = withContext(Dispatchers.IO) {
        val path = if (page <= 1) "$baseUrl/anime/" else "$baseUrl/anime/page/$page/"
        listing("$path?status=&type=&order=update")
    }

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = withContext(Dispatchers.IO) {
        if (query.isBlank()) {
            return@withContext listing(if (page <= 1) "$baseUrl/anime/" else "$baseUrl/anime/page/$page/")
        }
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val searchUrl = if (page <= 1) "$baseUrl/?s=$encoded" else "$baseUrl/page/$page/?s=$encoded"
        val html = executeText(searchUrl)
        val cards = parseCards(html)
        MangasPage(cards, hasNextPage = cards.isNotEmpty() && AnimestreamParser.NEXT_LINK.containsMatchIn(html))
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = withContext(Dispatchers.IO) {
        if (!fetchDetails && !fetchChapters) return@withContext SMangaUpdate(manga, chapters)
        val html = executeText(absolute(manga.url))
        val updatedManga = if (fetchDetails) parseDetails(html, manga) else manga
        val updatedChapters = if (fetchChapters) parseEpisodes(html, manga.url) else chapters
        SMangaUpdate(updatedManga, updatedChapters)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> =
        getVideoList(chapter).mapIndexed { index, video ->
            Page(index = index, url = video.url, imageUrl = video.videoUrl ?: video.url)
        }

    override suspend fun getVideoList(chapter: SChapter): List<Video> = withContext(Dispatchers.IO) {
        val pageUrl = absolute(chapter.url)
        val html = runCatching { executeText(pageUrl) }.getOrDefault("")
        val expanded = AnimestreamParser.expandedHtml(html)

        val videos = mutableListOf<Video>()
        val excluded = mutableSetOf<String>()
        val seenStreamUrls = mutableSetOf<String>()
        DailymotionParser.accessIds(expanded).forEachIndexed { mirrorIdx, accessId ->
            runCatching { resolveDailymotion(excluded, accessId) }.getOrNull()?.forEach { candidate ->
                val key = candidate.videoUrl ?: candidate.url
                if (seenStreamUrls.add(key)) {
                    val label = if (mirrorIdx == 0) candidate.quality else "Mirror ${mirrorIdx + 1} · ${candidate.quality}"
                    videos += Video(
                        url = candidate.url,
                        quality = label,
                        videoUrl = candidate.videoUrl,
                        headers = candidate.headers,
                        subtitleTracks = candidate.subtitleTracks,
                    )
                }
            }
        }
        run {
            ArchiveMirrors.select(AnimestreamParser.embedUrls(expanded), excluded).forEachIndexed { idx, embed ->
                val hostLabel = AnimestreamParser.embedHostLabel(embed)
                val suffix = if (idx == 0) "" else " #${idx + 1}"
                videos += Video(
                    url = embed,
                    quality = "$hostLabel Embed$suffix (WebView)",
                    videoUrl = embed,
                    headers = headers,
                )
            }
        }
        if (videos.isEmpty()) {
            videos += Video(
                url = pageUrl,
                quality = "Episode Page (No Direct Stream)",
                videoUrl = pageUrl,
                headers = headers,
            )
        }
        videos
    }

    private fun listing(url: String): MangasPage {
        val candidates = listOf(
            url,
            "$baseUrl/anime/",
            "$baseUrl/anime/?status=&type=&order=update",
        ).distinct()
        var html = ""
        var cards: List<SManga> = emptyList()
        for (candidate in candidates) {
            html = executeText(candidate)
            cards = parseCards(html)
            if (cards.isNotEmpty()) break
        }
        val hasNext = AnimestreamParser.NEXT_LINK.containsMatchIn(html) || cards.size >= AnimestreamParser.PAGE_SIZE
        return MangasPage(cards, hasNext)
    }

    private fun parseCards(html: String): List<SManga> =
        AnimestreamParser.parseCards(html, baseUrl, rootSeriesCards).map { card ->
            SManga.create().apply {
                url = card.url
                title = card.title
                thumbnail_url = card.thumbnailUrl
                status = SManga.UNKNOWN
                initialized = false
            }
        }

    private fun parseDetails(html: String, fallback: SManga): SManga {
        val parsed = AnimestreamParser.parseDetails(
            html = html,
            fallbackTitle = fallback.title,
            fallbackThumbnail = fallback.thumbnail_url,
            fallbackAuthor = fallback.author,
            fallbackGenre = fallback.genre,
            fallbackDescription = fallback.description,
        )
        return SManga.create().apply {
            url = fallback.url
            title = parsed.title
            thumbnail_url = parsed.thumbnailUrl
            status = parsed.status
            author = parsed.author
            genre = parsed.genre
            description = parsed.description
            initialized = true
        }
    }

    private fun parseEpisodes(html: String, mangaUrl: String): List<SChapter> =
        AnimestreamParser.parseEpisodes(html, mangaUrl, baseUrl).map { episode ->
            SChapter.create().apply {
                url = episode.url
                name = episode.name
                chapter_number = episode.chapterNumber
                date_upload = episode.dateUpload
            }
        }

    private fun dailymotionHeaders(): Headers = DailymotionHeaders.playback(headers)

    private fun resolveDailymotion(excluded: MutableSet<String>, accessId: String): List<Video> {
        val payload = try {
            executeText(
                "https://www.dailymotion.com/player/metadata/video/$accessId",
                DailymotionHeaders.metadata(headers),
            )
        } catch (e: java.io.IOException) {
            if (e.message == "HTTP 404" || e.message == "HTTP 410") excluded += accessId
            throw e
        }
        if (ArchiveMirrors.deleted(payload) || DailymotionParser.parseMetadata(payload).isNotEmpty()) {
            excluded += accessId
        }
        val dmHeaders = dailymotionHeaders()
        return DailymotionParser.parseMetadata(payload).map { stream ->
            Video(
                url = "https://www.dailymotion.com/embed/video/$accessId",
                quality = stream.quality,
                videoUrl = stream.url,
                headers = dmHeaders,
                subtitleTracks = stream.subtitles.map { SubtitleTrack(url = it.url, lang = it.lang) },
            )
        }
    }

    private fun executeText(url: String, requestHeaders: Headers = headers): String {
        val cleanUrl = url.trim().replace("\n", "").replace("\r", "")
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            return ""
        }
        val finalHeaders = if (requestHeaders["User-Agent"].isNullOrBlank()) {
            requestHeaders.newBuilder().set("User-Agent", "XianStream/2.0 (Android)").build()
        } else {
            requestHeaders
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
}
