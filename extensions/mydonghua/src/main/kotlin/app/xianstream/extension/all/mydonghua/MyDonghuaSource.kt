package app.xianstream.extension.all.mydonghua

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

/**
 * MyDonghua extension for XianStream (libVersion 2.0).
 *
 * Series browsing uses the public WordPress REST API (`/wp-json/wp/v2/anime`) for the
 * latest-updates feed, the `/anime/` archive for the popular catalogue, and the site
 * search for queries. Episode pages expose the Dailymotion embed directly or through
 * base64-encoded server buttons; playback is resolved through Dailymotion's public
 * player metadata endpoint with subtitle tracks.
 */
class MyDonghuaSource : HttpSource(), VideoSource {

    override val name: String = "MyDonghua"
    override val baseUrl: String = "https://mydonghua.com"
    override val lang: String = "en"
    override val supportsLatest: Boolean = true

    override suspend fun getPopularManga(page: Int): MangasPage = withContext(Dispatchers.IO) {
        val url = if (page <= 1) "$baseUrl/anime/" else "$baseUrl/anime/page/$page/"
        val html = executeText(url)
        MangasPage(parseCards(html), hasNextPage = NEXT_PAGE.containsMatchIn(html))
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage = withContext(Dispatchers.IO) {
        latestFromApi(page)
    }

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = withContext(Dispatchers.IO) {
        if (query.isBlank()) {
            val url = if (page <= 1) "$baseUrl/anime/" else "$baseUrl/anime/page/$page/"
            val html = executeText(url)
            return@withContext MangasPage(parseCards(html), NEXT_PAGE.containsMatchIn(html))
        }
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val searchUrl = if (page <= 1) "$baseUrl/?s=$encoded" else "$baseUrl/page/$page/?s=$encoded"
        val html = executeText(searchUrl)
        val cards = parseCards(html)
        MangasPage(cards, hasNextPage = cards.isNotEmpty() && NEXT_PAGE.containsMatchIn(html))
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
        val expanded = expandedHtml(html)

        val videos = mutableListOf<Video>()
        val seenStreamUrls = mutableSetOf<String>()
        dailymotionAccessIds(expanded).forEachIndexed { mirrorIdx, accessId ->
            runCatching { resolveDailymotion(accessId) }.getOrNull()?.forEach { candidate ->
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
        if (videos.isEmpty()) {
            embedUrls(expanded).take(3).forEachIndexed { idx, embed ->
                val hostLabel = embedHostLabel(embed)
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

    // -------------------------------------------------------------------- latest

    private fun latestFromApi(page: Int): MangasPage {
        val fields = "id,link,title,modified,featured_media,slug"
        val apiUrl = "$baseUrl/wp-json/wp/v2/anime" +
            "?per_page=$PAGE_SIZE&page=$page&orderby=modified&order=desc&_fields=$fields"
        val array = runCatching { JSONArray(executeText(apiUrl).trim()) }.getOrNull()
            ?: return MangasPage(emptyList(), false)

        val rows = mutableListOf<ApiRow>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val link = item.optString("link")
            if (link.isBlank()) continue
            val title = item.optJSONObject("title")?.optString("rendered").orEmpty()
            rows += ApiRow(
                link = link,
                title = cleanText(title),
                coverId = item.optInt("featured_media", 0),
            )
        }

        val covers = resolveCovers(rows.map { it.coverId }.filter { it > 0 }.distinct())
        val mangas = rows.map { row ->
            SManga.create().apply {
                url = relative(row.link)
                title = row.title
                thumbnail_url = covers[row.coverId]
                status = SManga.UNKNOWN
                initialized = false
            }
        }
        return MangasPage(mangas, array.length() >= PAGE_SIZE)
    }

    private fun resolveCovers(ids: List<Int>): Map<Int, String> {
        if (ids.isEmpty()) return emptyMap()
        val url = "$baseUrl/wp-json/wp/v2/media" +
            "?include=${ids.joinToString(",")}&per_page=100&_fields=id,source_url"
        val array = runCatching { JSONArray(executeText(url).trim()) }.getOrNull()
            ?: return emptyMap()
        val result = mutableMapOf<Int, String>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val source = item.optString("source_url")
            if (source.isNotBlank()) result[item.optInt("id", 0)] = source
        }
        return result
    }

    // ------------------------------------------------------------------ listings

    private fun parseCards(html: String): List<SManga> {
        val found = LinkedHashMap<String, SManga>()
        for (match in CARD_LINK.findAll(html)) {
            val tag = match.value
            val href = attr(tag, "href") ?: continue
            if (!href.contains("/anime/") && !href.contains("/donghua/")) continue
            val key = relative(href)
            if (found.containsKey(key)) continue

            val tail = html.substring(
                match.range.last + 1,
                minOf(html.length, match.range.last + 2600),
            )
            val title = attr(tag, "aria-label")
                ?: firstGroup(tail, CARD_TITLE)
                ?: key.substringAfterLast("/").replace('-', ' ')
            val statusText = firstGroup(tail, CARD_STATUS).orEmpty()

            found[key] = SManga.create().apply {
                url = key
                this.title = cleanText(title)
                thumbnail_url = firstImage(tail)
                status = mapStatus(statusText)
                initialized = false
            }
        }
        return found.values.toList()
    }

    // -------------------------------------------------------------------- details

    private fun parseDetails(html: String, fallback: SManga): SManga = SManga.create().apply {
        url = fallback.url
        title = firstGroup(html, H1_TITLE)?.let(::cleanText)?.ifBlank { null } ?: fallback.title
        thumbnail_url = firstGroup(html, POSTER_BLOCK)?.let(::firstImage)
            ?: fallback.thumbnail_url

        val statusText = firstGroup(html, STATUS_LINE)?.let(::cleanText)
        status = mapStatus(statusText.orEmpty())
        author = firstGroup(html, STUDIO_LINE)?.let(::cleanText) ?: fallback.author
        genre = genres(html).ifBlank { fallback.genre }
        description = buildDescription(html, fallback.description)
        initialized = true
    }

    private fun genres(html: String): String =
        GENRE_LINK.findAll(html)
            .map { cleanText(it.groupValues[1]) }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(", ")

    private fun buildDescription(html: String, fallback: String?): String {
        val meta = listOf(
            firstGroup(html, STATUS_LINE)?.let { "Status: ${cleanText(it)}" },
            firstGroup(html, TYPE_LINE)?.let { "Type: ${cleanText(it)}" },
            firstGroup(html, YEAR_LINE)?.let { "Year: ${cleanText(it)}" },
            firstGroup(html, STUDIO_LINE)?.let { "Studio: ${cleanText(it)}" },
            firstGroup(html, ALT_NAMES)?.let { "Alternative: ${cleanText(it)}" },
        ).filterNotNull()

        val synopsis = firstGroup(html, SYNOPSIS_BLOCK)
            ?.let(::cleanText)
            ?.take(4000)
            .orEmpty()

        return (meta + synopsis).joinToString("\n\n").ifBlank { fallback.orEmpty() }
    }

    // ----------------------------------------------------------------- chapters

    private fun parseEpisodes(html: String, mangaUrl: String): List<SChapter> {
        val found = LinkedHashMap<String, SChapter>()
        for (match in EPISODE_CARD.findAll(html)) {
            val tag = match.value
            val href = attr(tag, "href") ?: continue
            if (!href.contains("/watch/")) continue
            val key = relative(href)
            if (found.containsKey(key)) continue

            val tail = html.substring(
                match.range.last + 1,
                minOf(html.length, match.range.last + 1200),
            )
            val name = firstGroup(tail, EPISODE_NAME)?.let(::cleanText)
                ?.ifBlank { null }
                ?: "Episode ${attr(tag, "data-ep").orEmpty()}"
            val meta = firstGroup(tail, EPISODE_META)?.let(::cleanText).orEmpty()

            found[key] = SChapter.create().apply {
                url = key
                this.name = name
                chapter_number = chapterNumber(attr(tag, "data-ep").orEmpty(), meta, name)
                date_upload = parseDate(meta)
            }
        }

        // Fallback scan: recover any watch links for this series outside the
        // primary cards (variant markup, hidden blocks, latest-episode links).
        val slugFromUrl = mangaUrl.trim().trimEnd('/').substringAfterLast('/').substringBefore('?')
        val watchSlug = found.values.firstOrNull()?.url
            ?.let { WATCH_SLUG.find(it)?.groupValues?.get(1) }
            ?: slugFromUrl
        if (watchSlug.isNotBlank()) {
            for (match in A_TAG.findAll(html)) {
                val href = attr(match.value, "href") ?: continue
                if (!href.contains("/watch/$watchSlug.html/")) continue
                val key = relative(href)
                if (found.containsKey(key)) continue
                val epNumber = TRAILING_EPISODE_NUMBER.find(key.substringBefore('?'))
                    ?.groupValues?.get(1).orEmpty()
                if (epNumber.isBlank()) continue

                val tail = html.substring(
                    match.range.last + 1,
                    minOf(html.length, match.range.last + 1200),
                )
                val name = firstGroup(tail, EPISODE_NAME)?.let(::cleanText)
                    ?.ifBlank { null }
                    ?: "Episode $epNumber"
                val meta = firstGroup(tail, EPISODE_META)?.let(::cleanText).orEmpty()

                found[key] = SChapter.create().apply {
                    url = key
                    this.name = name
                    chapter_number = chapterNumber(attr(match.value, "data-ep").orEmpty(), epNumber, meta, name)
                    date_upload = parseDate(meta)
                }
            }
        }

        if (found.isEmpty()) {
            val watch = WATCH_NOW.find(html)?.value
            val href = watch?.let { attr(it, "href") }
            if (href != null) {
                val key = relative(href)
                found[key] = SChapter.create().apply {
                    url = key
                    name = "Latest Episode"
                    chapter_number = 1f
                    date_upload = firstGroup(html, EPISODE_META)?.let(::cleanText)?.let(::parseDate) ?: 0L
                }
            }
        }

        val chapters = found.values.toList()
        chapters.forEachIndexed { index, chapter ->
            if (chapter.chapter_number < 0f) {
                chapter.chapter_number = (chapters.size - index).toFloat()
            }
        }
        return chapters
    }

    // ------------------------------------------------------------------ playback

    private fun expandedHtml(html: String): String {
        val builder = StringBuilder(html)
        for (match in DATA_EMBED.findAll(html)) {
            val value = match.groupValues[1]
            if (value.length < 32) continue
            runCatching {
                val decoded = String(android.util.Base64.decode(value, android.util.Base64.DEFAULT))
                if (decoded.contains("<iframe", ignoreCase = true)) {
                    builder.append('\n').append(decoded)
                }
            }
        }
        for (match in MIRROR_OPTION.findAll(html)) {
            val value = match.groupValues[1]
            if (value.length < 32 || value.startsWith("http")) continue
            runCatching {
                val decoded = String(android.util.Base64.decode(value, android.util.Base64.DEFAULT))
                if (decoded.contains("<iframe", ignoreCase = true)) {
                    builder.append('\n').append(decoded)
                }
            }
        }
        return builder.toString()
    }

    private fun dailymotionAccessIds(html: String): List<String> {
        val ids = LinkedHashSet<String>()
        for (m in DM_URL.findAll(html)) {
            ids += m.groupValues[1]
            if (ids.size >= 4) break
        }
        if (ids.size < 4) {
            for (m in DM_DATA_VIDEO.findAll(html)) {
                ids += m.groupValues[1]
                if (ids.size >= 4) break
            }
        }
        return ids.toList()
    }

    private fun dailymotionHeaders(): Headers = headers.newBuilder()
        .set("Referer", "https://www.dailymotion.com/")
        .set("Origin", "https://www.dailymotion.com")
        .build()

    private fun resolveDailymotion(accessId: String): List<Video> {
        val payload = executeText("https://www.dailymotion.com/player/metadata/video/$accessId")
        if (payload.isBlank() || !payload.trimStart().startsWith("{")) return emptyList()
        val root = JSONObject(payload)
        val subtitles = parseSubtitles(root)
        val dmHeaders = dailymotionHeaders()
        val videos = mutableListOf<Video>()
        val seen = mutableSetOf<String>()

        val qualities = root.optJSONObject("qualities") ?: return videos
        val auto = qualities.optJSONArray("auto")
        if (auto != null && auto.length() > 0) {
            val item = auto.optJSONObject(0)
            val url = item?.optString("url").orEmpty().trim()
            if (url.isNotBlank() && seen.add(url)) {
                videos += Video(
                    url = url,
                    quality = "Auto HLS",
                    videoUrl = url,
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
                quality = if (height > 0) "${height}p" else "Video",
                videoUrl = streamUrl,
                headers = dmHeaders,
                subtitleTracks = subtitles,
            )
        }
        return videos
    }

    private fun embedHostLabel(url: String): String = when {
        url.contains("dailymotion", ignoreCase = true) -> "Dailymotion"
        url.contains("rumble", ignoreCase = true) -> "Rumble"
        url.contains("ok.ru", ignoreCase = true) -> "OK.ru"
        url.contains("youtube", ignoreCase = true) || url.contains("youtu.be", ignoreCase = true) -> "YouTube"
        else -> url.substringAfter("://").substringBefore('/').removePrefix("www.").ifBlank { "External" }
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

    private fun embedUrls(html: String): List<String> {
        val result = LinkedHashSet<String>()
        for (match in IFRAME_TAG.findAll(html)) {
            val tag = match.value
            val src = attr(tag, "data-litespeed-src")
                ?: attr(tag, "data-src")
                ?: attr(tag, "src")
                ?: continue
            if (!src.startsWith("http")) continue
            if (src.contains("about:blank")) continue
            if (src.contains("t.co/") || src.contains("googlesyndication") || src.contains("doubleclick")) continue
            result += src
        }
        return result.toList()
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

    private fun relative(url: String): String =
        url.removePrefix(baseUrl).ifBlank { "/" }

    private fun attr(tag: String, name: String): String? {
        val pattern = "\\b" + Regex.escape(name) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')"
        val match = Regex(pattern, RegexOption.IGNORE_CASE).find(tag) ?: return null
        val raw = match.groupValues[1].ifBlank { match.groupValues[2] }
        return unescape(raw)
    }

    private fun firstGroup(html: String, regex: Regex): String? =
        regex.find(html)?.groupValues?.get(1)

    private fun firstImage(block: String): String? {
        for (match in IMG_TAG.findAll(block)) {
            val candidates = listOf(
                attr(match.value, "data-litespeed-src"),
                attr(match.value, "data-lazy-src"),
                attr(match.value, "data-src"),
                attr(match.value, "src"),
            )
            for (raw in candidates) {
                val src = raw?.trim().orEmpty()
                if (src.isBlank() || src.startsWith("data:", ignoreCase = true)) continue
                if (src.startsWith("//")) return "https:$src"
                if (src.startsWith("http://", ignoreCase = true) || src.startsWith("https://", ignoreCase = true)) {
                    return src
                }
            }
        }
        return null
    }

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

    private fun chapterNumber(vararg values: String): Float {
        for (value in values) {
            val number = NUMBER.find(value)?.groupValues?.get(1)?.toFloatOrNull()
            if (number != null) return number
        }
        return -1f
    }

    private fun parseDate(raw: String): Long {
        val text = DATE_TEXT.find(raw)?.value?.trim() ?: raw.trim()
        for (pattern in DATE_PATTERNS) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).parse(text)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

    private data class ApiRow(val link: String, val title: String, val coverId: Int)

    companion object {
        private const val PAGE_SIZE = 24

        private val CARD_LINK = Regex(
            """<a\s+[^>]*class=["'][^"']*(?:anime-thumb-link|card-link)[^"']*["'][^>]*>""",
            RegexOption.IGNORE_CASE,
        )
        private val CARD_TITLE = Regex(
            """<h[23][^>]*class="[^"]*(?:anime-title|card-title)[^"]*"[^>]*>(.*?)</h[23]>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val CARD_STATUS = Regex(
            """class="[^"]*(?:badge-top-left|badge badge-status)[^"]*"[^>]*>\s*([^<]+)""",
            RegexOption.IGNORE_CASE,
        )
        private val NEXT_PAGE = Regex(
            """class=["'][^"']*next page-numbers""",
            RegexOption.IGNORE_CASE,
        )

        private val IMG_TAG = Regex("""<img\s+[^>]*>""", RegexOption.IGNORE_CASE)
        private val A_TAG = Regex("""<a\s+[^>]*>""", RegexOption.IGNORE_CASE)
        private val IFRAME_TAG = Regex("""<iframe\s+[^>]*>""", RegexOption.IGNORE_CASE)
        private val DATA_EMBED = Regex("""data-embed=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val MIRROR_OPTION = Regex("""<option[^>]+value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

        private val H1_TITLE = Regex("""<h1[^>]*>(.*?)</h1>""", RegexOption.DOT_MATCHES_ALL)
        private val POSTER_BLOCK = Regex(
            """<div class="img-single"[^>]*>(.*?)</div>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val SYNOPSIS_BLOCK = Regex(
            """<div class="[^"]*synopsis-content[^"]*"[^>]*>(.*?)</div>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val ALT_NAMES = Regex("""<p class="italic"[^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
        private val GENRE_LINK = Regex(
            """<a[^>]*href="[^"]*/genres/[^"]*"[^>]*>([^<]+)</a>""",
            RegexOption.IGNORE_CASE,
        )
        private val STATUS_LINE = Regex("""<strong>Status:</strong>\s*([^<]+)""", RegexOption.IGNORE_CASE)
        private val TYPE_LINE = Regex("""<strong>Type:</strong>\s*([^<]+)""", RegexOption.IGNORE_CASE)
        private val YEAR_LINE = Regex("""<strong>Year:</strong>\s*([^<]+)""", RegexOption.IGNORE_CASE)
        private val STUDIO_LINE = Regex(
            """class="[^"]*badge-studio[^"]*"[^>]*>([^<]+)<""",
            RegexOption.IGNORE_CASE,
        )

        private val EPISODE_CARD = Regex(
            """<a\s+[^>]*class=["'][^"']*episode-card[^"']*["'][^>]*>""",
            RegexOption.IGNORE_CASE,
        )
        private val EPISODE_NAME = Regex(
            """<h4[^>]*itemprop=["']name["'][^>]*>(.*?)</h4>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val EPISODE_META = Regex("""<div[^>]*class=["'][^"']*episode-info[^"']*["'][^>]*>.*?<p>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
        private val WATCH_NOW = Regex("""<a[^>]*class="[^"]*watch-now[^"]*"[^>]*>""", RegexOption.IGNORE_CASE)

        private val DM_URL = Regex(
            """(?:geo\.dailymotion\.com/player/[^"']*?[?&]video=|dailymotion\.com/(?:embed/)?video/|player\.dailymotion\.com/[^"']*?[?&]video=)([A-Za-z0-9]+)""",
            RegexOption.IGNORE_CASE,
        )
        private val DM_DATA_VIDEO = Regex("""data-video=["']([A-Za-z0-9]+)["']""", RegexOption.IGNORE_CASE)

        private val WATCH_SLUG = Regex("""^/watch/([^/]+)\.html/""")
        private val TRAILING_EPISODE_NUMBER = Regex("""(\d+)/?$""")

        private val NUMERIC_ENTITY = Regex("""&#(\d+);""")
        private val HEX_ENTITY = Regex("""&#[xX]([0-9a-fA-F]+);""")
        private val NUMBER = Regex("""(\d+(?:\.\d+)?)""")
        private val DATE_TEXT = Regex("""[A-Z][a-z]+ \d{1,2}, \d{4}""")
        private val DATE_PATTERNS = listOf("MMMM d, yyyy", "MMM d, yyyy", "yyyy-MM-dd")
    }
}
