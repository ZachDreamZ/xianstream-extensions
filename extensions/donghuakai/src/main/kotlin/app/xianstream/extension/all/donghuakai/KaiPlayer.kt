package app.xianstream.extension.all.donghuakai

import app.xianstream.extension.common.DailymotionParser
import org.json.JSONObject
import java.net.URLEncoder

internal data class KaiEntry(
    /** Dailymotion video id, when one could be resolved. */
    val accessId: String?,
    /** Legacy https embed URL, kept for the WebView fallback. */
    val embedUrl: String?,
    val prefix: String,
)

/**
 * Turns DonghuaKai `/api/watch/<slug>/<ep>/token` sources into Dailymotion ids.
 *
 * Older responses carry an `embed_url`; current ones only carry a numeric `source_id`,
 * which must be exchanged for a short-lived token (`/api/player/stream-token`) and then
 * for the player wrapper page (`/api/player/embed?t=`) that embeds the Dailymotion id.
 * The site checks the Referer, so every call sends the episode page as Referer.
 */
internal object KaiPlayer {
    private const val MAX_SOURCES = 6
    private val PATH_PART = Regex("""[A-Za-z0-9._-]{1,160}""")

    fun entries(
        baseUrl: String,
        slug: String,
        episode: String,
        fetch: (url: String, referer: String) -> String,
    ): List<KaiEntry> {
        if (!PATH_PART.matches(slug) || !PATH_PART.matches(episode) || slug.all { it == '.' }) return emptyList()
        val page = "$baseUrl/watch/$slug/$episode"
        val sources = json(fetch("$baseUrl/api/watch/$slug/$episode/token", page))?.optJSONObject("sources")
            ?: return emptyList()

        val entries = mutableListOf<KaiEntry>()
        val seen = mutableSetOf<String>()
        for (server in sources.keys()) {
            val items = sources.optJSONArray(server) ?: continue
            for (i in 0 until items.length()) {
                if (seen.size >= MAX_SOURCES) break
                val item = items.optJSONObject(i) ?: continue
                val embed = DailymotionParser.safeUrl(item.optString("embed_url"))
                val sourceId = item.opt("source_id")?.toString()?.trim()?.takeIf { it.matches(Regex("""\d{1,18}""")) && it.trimStart('0').isNotEmpty() }
                val key = embed ?: sourceId?.let { "id:$it" } ?: continue
                if (!seen.add(key)) continue
                val prefix = listOf(item.optString("language"), item.optString("label"))
                    .map { it.trim() }
                    .filter { it.isNotBlank() && it != "null" }
                    .distinct()
                    .joinToString(" • ")
                if (embed != null) {
                    entries += KaiEntry(DailymotionParser.firstAccessId(embed), embed, prefix)
                } else if (sourceId != null) {
                    val accessId = runCatching { resolveSourceId(baseUrl, page, slug, episode, sourceId, fetch) }.getOrNull()
                    if (accessId != null) entries += KaiEntry(accessId, null, prefix)
                }
            }
        }
        return entries.sortedBy { if (it.accessId != null) 0 else 1 }
    }

    private fun resolveSourceId(
        baseUrl: String,
        page: String,
        slug: String,
        episode: String,
        sourceId: String,
        fetch: (String, String) -> String,
    ): String? {
        val tokenUrl = "$baseUrl/api/player/stream-token?slug=${enc(slug)}&ep=${enc(episode)}&sourceId=${enc(sourceId)}"
        val token = json(fetch(tokenUrl, page))?.optString("token")?.trim()
        if (token.isNullOrBlank() || token == "null" || token.length > 4096) return null
        return DailymotionParser.firstAccessId(fetch("$baseUrl/api/player/embed?t=${enc(token)}", page))
    }

    private fun json(raw: String): JSONObject? =
        raw.takeIf { it.trimStart().startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
