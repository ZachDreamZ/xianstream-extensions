package app.xianstream.extension.common

import org.json.JSONObject

data class ParsedSubtitle(
    val url: String,
    val lang: String,
)

data class ParsedStream(
    val url: String,
    val quality: String,
    val subtitles: List<ParsedSubtitle>,
)

object DailymotionParser {
    val DM_URL = Regex(
        """(?:\b(?:geo|player)\.dailymotion\.com/[^"'\s<>]*?[?&]video=|\bdailymotion\.com/(?:embed/)?video/|\bdai\.ly/)([A-Za-z0-9]{5,40})\b""",
        RegexOption.IGNORE_CASE,
    )
    val DM_DATA_VIDEO = Regex("""data-video\s*=\s*["']([A-Za-z0-9]{5,40})["']""", RegexOption.IGNORE_CASE)

    /** Plain https URL without embedded credentials or whitespace. */
    private val SAFE_HTTPS = Regex("""^https://[A-Za-z0-9.-]+(?::\d{1,5})?(?:[/?#]\S*)?$""", RegexOption.IGNORE_CASE)

    /** Undo the JSON/HTML escaping pages apply to embed URLs (`\/`, `&amp;`). */
    fun normalize(text: String): String = text.replace("\\/", "/").replace("&amp;", "&")

    fun accessIds(html: String, limit: Int = 4): List<String> {
        val text = normalize(html)
        val ids = LinkedHashSet<String>()
        for (match in DM_URL.findAll(text)) {
            ids += match.groupValues[1]
            if (ids.size >= limit) break
        }
        if (ids.size < limit) {
            for (match in DM_DATA_VIDEO.findAll(text)) {
                ids += match.groupValues[1]
                if (ids.size >= limit) break
            }
        }
        return ids.toList()
    }

    fun firstAccessId(text: String): String? = accessIds(text, limit = 1).firstOrNull()

    fun safeUrl(value: String?): String? = value?.trim()?.takeIf { SAFE_HTTPS.matches(it) }

    fun parseMetadata(payload: String, qualityPrefix: String = ""): List<ParsedStream> {
        if (payload.isBlank() || !payload.trimStart().startsWith("{")) return emptyList()
        val root = runCatching { JSONObject(payload) }.getOrNull() ?: return emptyList()
        return parseMetadata(root, qualityPrefix)
    }

    fun parseMetadata(root: JSONObject, qualityPrefix: String = ""): List<ParsedStream> {
        val qualities = root.optJSONObject("qualities") ?: return emptyList()
        val subtitles = parseSubtitles(root)
        val videos = mutableListOf<ParsedStream>()
        val seen = mutableSetOf<String>()
        val prefix = qualityPrefix.ifBlank { null }?.let { "$it • " } ?: ""

        val auto = qualities.optJSONArray("auto")
        if (auto != null) {
            for (i in 0 until auto.length()) {
                val item = auto.optJSONObject(i) ?: continue
                val url = safeUrl(item.optString("url")) ?: continue
                if (!isMedia(url, item.optString("type"))) continue
                if (seen.add(url)) {
                    videos += ParsedStream(url = url, quality = "${prefix}Auto HLS", subtitles = subtitles)
                    break
                }
            }
        }

        val candidates = mutableListOf<Pair<Int, String>>()
        for (key in qualities.keys()) {
            if (key == "auto") continue
            val height = key.removeSuffix("p").toIntOrNull()?.takeIf { it in 1..8640 } ?: 0
            val arr = qualities.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val streamUrl = safeUrl(item.optString("url")) ?: continue
                if (!isMedia(streamUrl, item.optString("type")) || !seen.add(streamUrl)) continue
                candidates += height to streamUrl
            }
        }
        candidates.sortedByDescending { it.first }.forEach { (height, streamUrl) ->
            videos += ParsedStream(
                url = streamUrl,
                quality = if (height > 0) "${prefix}${height}p" else "${prefix}Video",
                subtitles = subtitles,
            )
        }
        return videos
    }

    fun parseSubtitles(root: JSONObject): List<ParsedSubtitle> {
        val result = mutableListOf<ParsedSubtitle>()
        val seen = mutableSetOf<String>()
        val data = root.optJSONObject("subtitles")?.optJSONObject("data") ?: return result
        for (key in data.keys()) {
            val entry = data.optJSONObject(key) ?: continue
            val urls = entry.optJSONArray("urls") ?: continue
            val subtitleUrl = (0 until urls.length()).firstNotNullOfOrNull { safeUrl(urls.optString(it)) } ?: continue
            if (!seen.add(subtitleUrl)) continue
            result += ParsedSubtitle(url = subtitleUrl, lang = entry.optString("label", key))
        }
        return result
    }

    /** Only HLS playlists and MP4 files are playable/downloadable; drop anything else. */
    private fun isMedia(url: String, type: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#')
        return type.contains("mpegurl", ignoreCase = true) ||
            type.startsWith("video/mp4", ignoreCase = true) ||
            path.endsWith(".m3u8", ignoreCase = true) ||
            path.endsWith(".mp4", ignoreCase = true)
    }
}
