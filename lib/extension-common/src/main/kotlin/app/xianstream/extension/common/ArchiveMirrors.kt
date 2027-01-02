package app.xianstream.extension.common

import java.net.URI
import org.json.JSONObject

/** Only provider pages, never arbitrary iframe ads. Keep direct media ahead of these lazy backups. */
object ArchiveMirrors {
    private val hosts = setOf(
        "ok.ru", "www.ok.ru", "rumble.com", "www.rumble.com", "play.streamplay.co.in",
        "animetimer.com", "www.animetimer.com", "anime1u.com", "www.anime1u.com",
        "geo.dailymotion.com", "player.dailymotion.com", "www.dailymotion.com", "dailymotion.com", "dai.ly",
        "filesunny-play.com", "embedorigin.cc", "emturbovid.com", "sblona.com", "www.fembed.com",
        "luciferdonghua.in", "nblmoviess.blogspot.com",
    )

    fun deleted(payload: String): Boolean {
        val error = runCatching { JSONObject(payload).optJSONObject("error") }.getOrNull() ?: return false
        return error.optString("code") == "DM002" ||
            error.optString("message").contains("content deleted", ignoreCase = true)
    }

    fun select(urls: List<String>, excluded: Set<String>): List<String> = urls.distinct().filter { url ->
        val uri = runCatching { URI(url) }.getOrNull() ?: return@filter false
        uri.scheme == "https" && uri.userInfo == null && uri.port in listOf(-1, 443) &&
            uri.host?.lowercase() in hosts && DailymotionParser.firstAccessId(url) !in excluded
    }.sortedBy { DailymotionParser.firstAccessId(it) != null }.take(3)
}
