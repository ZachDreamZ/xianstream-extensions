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
        """(?:geo\.dailymotion\.com/player/[^"']*?[?&]video=|dailymotion\.com/(?:embed/)?video/|player\.dailymotion\.com/[^"']*?[?&]video=)([A-Za-z0-9]+)""",
        RegexOption.IGNORE_CASE,
    )
    val DM_DATA_VIDEO = Regex("""data-video=["']([A-Za-z0-9]+)["']""", RegexOption.IGNORE_CASE)

    fun accessIds(html: String, limit: Int = 4): List<String> {
        val ids = LinkedHashSet<String>()
        for (match in DM_URL.findAll(html)) {
            ids += match.groupValues[1]
            if (ids.size >= limit) break
        }
        if (ids.size < limit) {
            for (match in DM_DATA_VIDEO.findAll(html)) {
                ids += match.groupValues[1]
                if (ids.size >= limit) break
            }
        }
        return ids.toList()
    }

    fun firstAccessId(text: String): String? = DM_URL.find(text)?.groupValues?.get(1)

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
        if (auto != null && auto.length() > 0) {
            val item = auto.optJSONObject(0)
            val url = item?.optString("url").orEmpty().trim()
            if (url.isNotBlank() && seen.add(url)) {
                videos += ParsedStream(url = url, quality = "${prefix}Auto HLS", subtitles = subtitles)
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
            if (urls.length() == 0) continue
            val subtitleUrl = urls.optString(0).trim()
            if (subtitleUrl.isBlank() || !seen.add(subtitleUrl)) continue
            result += ParsedSubtitle(url = subtitleUrl, lang = entry.optString("label", key))
        }
        return result
    }
}
