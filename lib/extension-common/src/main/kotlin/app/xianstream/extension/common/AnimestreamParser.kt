package app.xianstream.extension.common

import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedCard(
    val url: String,
    val title: String,
    val thumbnailUrl: String?,
)

data class ParsedDetails(
    val title: String,
    val thumbnailUrl: String?,
    val status: Int,
    val author: String?,
    val genre: String?,
    val description: String,
)

data class ParsedEpisode(
    val url: String,
    val name: String,
    val chapterNumber: Float,
    val dateUpload: Long,
)

object AnimestreamParser {
    const val PAGE_SIZE = 20
    const val STATUS_UNKNOWN = 0
    const val STATUS_ONGOING = 1
    const val STATUS_COMPLETED = 2
    const val STATUS_CANCELLED = 5
    const val STATUS_ON_HIATUS = 6

    val NEXT_LINK = Regex("""rel=["']next["']""", RegexOption.IGNORE_CASE)
    private val ITEMPROP_URL_ANCHOR =
        Regex("""<a\s+[^>]*itemprop=["']url["'][^>]*>""", RegexOption.IGNORE_CASE)
    private val IMG_TAG = Regex("""<img\s+[^>]*>""", RegexOption.IGNORE_CASE)
    private val A_TAG = Regex("""<a\s+[^>]*>""", RegexOption.IGNORE_CASE)
    private val IFRAME_TAG = Regex("""<iframe\s+[^>]*>""", RegexOption.IGNORE_CASE)
    private val MIRROR_OPTION = Regex("""<option[^>]+value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    private val H1_TITLE = Regex(
        """<h1[^>]*class=["'][^"']*entry-title[^"']*["'][^>]*>(.*?)</h1>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val DESC_BLOCK = Regex(
        """<div[^>]*class=["'][^"']*\bdesc\b[^"']*["'][^>]*>(.*?)</div>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val GENXED_BLOCK = Regex(
        """<div[^>]*class=["'][^"']*\bgenxed\b[^"']*["'][^>]*>(.*?)</div>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val GENRE_LINK = Regex("""<a[^>]*>([^<]+)</a>""", RegexOption.IGNORE_CASE)
    private val STATUS_LINE = Regex("""Status:</b>\s*([^<]+)""", RegexOption.IGNORE_CASE)
    private val STUDIO_LINE = Regex(
        """Studio:</b>\s*<a[^>]*>([^<]+)</a>""",
        RegexOption.IGNORE_CASE,
    )
    private val RELEASED_LINE = Regex("""Released:</b>\s*([^<]+)""", RegexOption.IGNORE_CASE)

    private val EPLISTER_BLOCK = Regex(
        """<div[^>]*class=["'][^"']*\beplister\b[^"']*["'][^>]*>(.*?)</ul>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val EPISODELIST_BLOCK = Regex(
        """<div[^>]*class=["'][^"']*\bepisodelist\b[^"']*["'][^>]*>(.*?)</ul>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val LI_BLOCK = Regex("""<li[^>]*>(.*?)</li>""", RegexOption.DOT_MATCHES_ALL)

    private val NUMBER = Regex("""(\d+(?:\.\d+)?)""")
    private val SLUG_EPISODE_NUMBER = Regex("""-(?:episode|ep|part|pt)-?(\d+)""", RegexOption.IGNORE_CASE)
    private val DATE_TEXT = Regex("""[A-Z][a-z]+ \d{1,2}, \d{4}""")
    private val DATE_PATTERNS = listOf("MMMM d, yyyy", "MMM d, yyyy", "yyyy-MM-dd")

    private val rootSeriesPath = Regex("""/[\p{L}\p{N}_%-]+/?""")
    private val episodePath = Regex("""-(?:episode|ep)-\d""", RegexOption.IGNORE_CASE)

    fun parseCards(html: String, baseUrl: String, rootSeriesCards: Boolean = false): List<ParsedCard> {
        val found = LinkedHashMap<String, ParsedCard>()
        for (match in ITEMPROP_URL_ANCHOR.findAll(html)) {
            val tag = match.value
            val href = HtmlText.attr(tag, "href") ?: continue
            val title = HtmlText.attr(tag, "title") ?: continue
            val key = relative(href, baseUrl)
            if (rootSeriesCards) {
                // Series and individual episodes share the same URL depth on these sites.
                if ("tip" !in HtmlText.attr(tag, "class").orEmpty().split(' ')) continue
                if (!rootSeriesPath.matches(key) || episodePath.containsMatchIn(key) || key.trim('/') == "anime") continue
            } else if (!href.contains("/anime/")) continue
            if (found.containsKey(key)) continue
            val tail = html.substring(
                match.range.last + 1,
                minOf(html.length, match.range.last + 1600),
            )
            found[key] = ParsedCard(
                url = key,
                title = HtmlText.cleanText(title),
                thumbnailUrl = firstImage(tail),
            )
        }
        return found.values.toList()
    }

    fun parseDetails(
        html: String,
        fallbackTitle: String,
        fallbackThumbnail: String?,
        fallbackAuthor: String?,
        fallbackGenre: String?,
        fallbackDescription: String?,
    ): ParsedDetails = ParsedDetails(
        title = HtmlText.cleanText(
            HtmlText.firstGroup(html, H1_TITLE) ?: metaContent(html, "og:title") ?: fallbackTitle,
        ),
        thumbnailUrl = metaContent(html, "og:image") ?: fallbackThumbnail,
        status = mapStatus(HtmlText.firstGroup(html, STATUS_LINE).orEmpty()),
        author = HtmlText.firstGroup(html, STUDIO_LINE)?.let(HtmlText::cleanText) ?: fallbackAuthor,
        genre = genres(html).ifBlank { fallbackGenre },
        description = buildDescription(html, fallbackDescription),
    )

    fun parseEpisodes(html: String, mangaUrl: String, baseUrl: String): List<ParsedEpisode> {
        val found = LinkedHashMap<String, ParsedEpisode>()

        val segment = HtmlText.firstGroup(html, EPLISTER_BLOCK)
            ?: HtmlText.firstGroup(html, EPISODELIST_BLOCK)
            ?: ""
        for (match in LI_BLOCK.findAll(segment)) {
            val inner = match.groupValues[1]
            val anchor = A_TAG.find(inner)?.value ?: continue
            val href = HtmlText.attr(anchor, "href") ?: continue
            if (!href.startsWith("http")) continue
            val key = relative(href, baseUrl)
            if (found.containsKey(key)) continue

            val number = divText(inner, "epl-num")
            val title = divText(inner, "epl-title")
            val date = divText(inner, "epl-date")
            val hrefNumber = SLUG_EPISODE_NUMBER.find(key.substringBefore("?"))?.groupValues?.get(1).orEmpty()
            val label = EpisodeLabels.number(number, hrefNumber, title)

            found[key] = ParsedEpisode(
                url = key,
                name = EpisodeLabels.name(title, label),
                chapterNumber = chapterNumber(label),
                dateUpload = parseDate(date),
            )
        }

        val slug = seriesSlug(mangaUrl)
        if (slug.isNotBlank()) {
            for (match in A_TAG.findAll(html)) {
                val href = HtmlText.attr(match.value, "href") ?: continue
                if (!href.startsWith("http")) continue
                val path = href.removePrefix(baseUrl)
                if (!path.contains("/$slug-episode-") &&
                    !path.contains("/$slug-part") &&
                    !path.contains("/$slug-pt-") &&
                    !path.contains("/$slug-ep-")
                ) {
                    continue
                }
                val key = relative(href, baseUrl)
                if (found.containsKey(key)) continue

                val tail = EpisodeLabels.linkBody(html, match.range.last + 1)
                val title = divText(tail, "epl-title")
                val numberText = divText(tail, "epl-num")
                val date = divText(tail, "epl-date")
                val hrefNumber = SLUG_EPISODE_NUMBER.find(key.substringBefore("?"))?.groupValues?.get(1).orEmpty()
                if (hrefNumber.isBlank() && title.isBlank() && numberText.isBlank()) continue

                val label = EpisodeLabels.number(numberText, hrefNumber, title)
                found[key] = ParsedEpisode(
                    url = key,
                    name = EpisodeLabels.name(title, label),
                    chapterNumber = chapterNumber(label),
                    dateUpload = parseDate(date),
                )
            }
        }

        val chapters = found.values.toMutableList()
        chapters.forEachIndexed { index, chapter ->
            if (chapter.chapterNumber < 0f) {
                chapters[index] = chapter.copy(chapterNumber = (chapters.size - index).toFloat())
            }
        }
        return chapters
    }

    fun expandedHtml(html: String): String {
        val builder = StringBuilder(html)
        for (match in MIRROR_OPTION.findAll(html)) {
            val value = match.groupValues[1]
            if (value.length < 32 || value.startsWith("http")) continue
            val decoded = HtmlText.decodeBase64(value) ?: continue
            if (decoded.contains("<iframe", ignoreCase = true)) {
                builder.append('\n').append(decoded)
            }
        }
        return builder.toString()
    }

    fun embedUrls(html: String): List<String> {
        val result = LinkedHashSet<String>()
        for (match in IFRAME_TAG.findAll(html)) {
            val tag = match.value
            val src = HtmlText.attr(tag, "data-litespeed-src")
                ?: HtmlText.attr(tag, "data-src")
                ?: HtmlText.attr(tag, "src")
                ?: continue
            if (!src.startsWith("http")) continue
            if (src.contains("about:blank")) continue
            if (src.contains("t.co/") || src.contains("googlesyndication") || src.contains("doubleclick")) continue
            result += src
        }
        for (match in MIRROR_OPTION.findAll(html)) {
            val value = match.groupValues[1]
            if (value.length < 32 || value.startsWith("http")) continue
            val decoded = HtmlText.decodeBase64(value) ?: continue
            for (iframe in IFRAME_TAG.findAll(decoded)) {
                val src = HtmlText.attr(iframe.value, "src") ?: continue
                if (src.startsWith("http")) result += src
            }
        }
        return result.sortedBy { url ->
            when {
                url.contains("dailymotion", ignoreCase = true) -> 0
                url.contains("rumble", ignoreCase = true) -> 1
                url.contains("ok.ru", ignoreCase = true) -> 2
                else -> 3
            }
        }
    }

    fun embedHostLabel(url: String): String = when {
        url.contains("dailymotion", ignoreCase = true) -> "Dailymotion"
        url.contains("rumble", ignoreCase = true) -> "Rumble"
        url.contains("ok.ru", ignoreCase = true) -> "OK.ru"
        url.contains("youtube", ignoreCase = true) || url.contains("youtu.be", ignoreCase = true) -> "YouTube"
        else -> url.substringAfter("://").substringBefore('/').removePrefix("www.").ifBlank { "External" }
    }

    fun relative(url: String, baseUrl: String): String =
        url.removePrefix(baseUrl).ifBlank { "/" }

    fun seriesSlug(url: String): String =
        url.trim().trimEnd('/').substringAfterLast('/').substringBefore('?')

    private fun buildDescription(html: String, fallback: String?): String {
        val meta = listOf(
            HtmlText.firstGroup(html, STATUS_LINE)?.let { "Status: ${HtmlText.cleanText(it)}" },
            HtmlText.firstGroup(html, STUDIO_LINE)?.let { "Studio: ${HtmlText.cleanText(it)}" },
            HtmlText.firstGroup(html, RELEASED_LINE)?.let { "Released: ${HtmlText.cleanText(it)}" },
        ).filterNotNull()

        val desc = HtmlText.firstGroup(html, DESC_BLOCK)
            ?.let(HtmlText::cleanText)
            ?.take(3500)
            .orEmpty()

        return (meta + desc).joinToString("\n\n").ifBlank { fallback.orEmpty() }
    }

    private fun genres(html: String): String {
        val block = HtmlText.firstGroup(html, GENXED_BLOCK) ?: return ""
        return GENRE_LINK.findAll(block)
            .map { HtmlText.cleanText(it.groupValues[1]) }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(", ")
    }

    private fun firstImage(block: String): String? {
        for (match in IMG_TAG.findAll(block)) {
            val candidates = listOf(
                HtmlText.attr(match.value, "data-litespeed-src"),
                HtmlText.attr(match.value, "data-lazy-src"),
                HtmlText.attr(match.value, "data-src"),
                HtmlText.attr(match.value, "src"),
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

    private fun metaContent(html: String, key: String): String? {
        val tag = Regex("""<meta[^>]+(?:property|name)=["']$key["'][^>]*>""", RegexOption.IGNORE_CASE)
            .find(html)?.value ?: return null
        return HtmlText.attr(tag, "content")
    }

    private fun divText(block: String, className: String): String =
        Regex("""<div[^>]*class=["'][^"']*\b$className\b[^"']*["'][^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
            .find(block)?.groupValues?.get(1)?.let(HtmlText::cleanText).orEmpty()

    private fun mapStatus(text: String): Int = when {
        text.contains("complete", ignoreCase = true) -> STATUS_COMPLETED
        text.contains("ongoing", ignoreCase = true) -> STATUS_ONGOING
        text.contains("hiatus", ignoreCase = true) -> STATUS_ON_HIATUS
        text.contains("cancel", ignoreCase = true) -> STATUS_CANCELLED
        else -> STATUS_UNKNOWN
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
}
