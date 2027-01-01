package app.xianstream.extension.all.donghuakai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class KaiPlayerTest {
    private val base = "https://donghuakai.com"
    private val page = "$base/watch/series/1"

    private fun query(url: String, name: String): String? =
        URI(url).rawQuery?.split('&')?.map { it.split('=', limit = 2) }
            ?.firstOrNull { it[0] == name }?.getOrNull(1)?.let { URLDecoder.decode(it, "UTF-8") }

    @Test
    fun resolvesNewSourceIdsWithRefererAndEncodedToken() {
        val calls = mutableListOf<Pair<String, String>>()
        val entries = KaiPlayer.entries(base, "series", "1") { url, referer ->
            val path = URI(url).rawPath
            calls += path to referer
            when (path) {
                "/api/watch/series/1/token" ->
                    """{"sources":{"s":[{"source_id":4},{"source_id":4},{"source_id":5,"label":"Mirror"},{"source_id":"1;drop"}]}}"""
                "/api/player/stream-token" -> {
                    if (query(url, "sourceId") == "4") error("stale mirror")
                    """{"token":"a+b/=&#"}"""
                }
                "/api/player/embed" -> if (query(url, "t") == "a+b/=&#") {
                    """<iframe src="https:\/\/geo.dailymotion.com\/player\/abc.html?a=1&amp;video=x12345"></iframe>"""
                } else {
                    ""
                }
                else -> error("unexpected request $url")
            }
        }
        assertTrue(calls.all { it.second == page })
        assertEquals(listOf(KaiEntry("x12345", null, "Mirror")), entries)
    }

    @Test
    fun keepsLegacyEmbedsAndRejectsUnsafeOnes() {
        val entries = KaiPlayer.entries(base, "series", "1") { _, _ ->
            """{"sources":{"a":[
                {"embed_url":"https://www.dailymotion.com/embed/video/x77777","language":"ENG"},
                {"embed_url":"http://www.dailymotion.com/embed/video/x88888"},
                {"embed_url":"https://other.example/player/1"}]}}"""
        }
        assertEquals(2, entries.size)
        assertEquals(KaiEntry("x77777", "https://www.dailymotion.com/embed/video/x77777", "ENG"), entries[0])
        assertNull(entries[1].accessId)
        assertEquals("https://other.example/player/1", entries[1].embedUrl)
    }

    @Test
    fun rejectsPathTraversalAndBadPayloads() {
        var called = false
        assertTrue(KaiPlayer.entries(base, "..", "1") { _, _ -> called = true; "" }.isEmpty())
        assertTrue(KaiPlayer.entries(base, "a/b", "1") { _, _ -> called = true; "" }.isEmpty())
        assertEquals(false, called)
        assertTrue(KaiPlayer.entries(base, "series", "1") { _, _ -> "<html>blocked</html>" }.isEmpty())
    }
}
