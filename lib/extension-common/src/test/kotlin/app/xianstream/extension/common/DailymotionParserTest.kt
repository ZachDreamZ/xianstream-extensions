package app.xianstream.extension.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailymotionParserTest {
    @Test
    fun signedStreamRefreshUsesPlayerHeadersWithoutLeakingSiteCredentials() {
        val source = okhttp3.Headers.Builder()
            .add("User-Agent", "Test Android")
            .add("Referer", "https://example.org/")
            .add("Cookie", "session=test")
            .build()
        val metadata = DailymotionHeaders.metadata(source)
        val media = DailymotionHeaders.playback(source)
        assertEquals("no-cache", metadata["Cache-Control"])
        assertEquals(null, media["Cache-Control"])
        for (headers in listOf(metadata, media)) {
            assertEquals("Test Android", headers["User-Agent"])
            assertEquals("https://www.dailymotion.com/", headers["Referer"])
            assertEquals("https://www.dailymotion.com", headers["Origin"])
            assertEquals(null, headers["Cookie"])
        }
    }

    @Test
    fun archiveMirrorsRejectAdsCredentialsAndKnownDeadIds() {
        val ok = "https://ok.ru/videoembed/123"
        val dm = "https://geo.dailymotion.com/player.html?video=xdead1"
        val urls = listOf(dm, "https://acceptable.a-ads.com/a", "https://ok.ru.evil.org/123",
            "https://user@ok.ru/video", "http://ok.ru/video", ok, ok)
        assertEquals(listOf(ok), ArchiveMirrors.select(urls, setOf("xdead1")))
        assertEquals(listOf(ok, dm), ArchiveMirrors.select(urls, emptySet()))
        assertTrue(ArchiveMirrors.deleted("""{"error":{"code":"DM002","message":"Content deleted."}}"""))
        assertTrue(!ArchiveMirrors.deleted("""{"error":{"code":"DM403"}}"""))
    }

    @Test
    fun parseMetadataPrefersAutoHlsThenDescendingHeights() {
        val payload = checkNotNull(javaClass.classLoader!!.getResource("fixtures/dailymotion-metadata.json")).readText()
        val streams = DailymotionParser.parseMetadata(payload)
        assertEquals(listOf("Auto HLS", "720p", "480p"), streams.map { it.quality })
        assertEquals("https://www.dailymotion.com/cdn/manifest/video/x8abcde.m3u8", streams[0].url)
        assertEquals(listOf("English", "Chinese"), streams[0].subtitles.map { it.lang })
    }

    @Test
    fun parseMetadataAppliesDonghuaKaiQualityPrefix() {
        val payload = checkNotNull(javaClass.classLoader!!.getResource("fixtures/dailymotion-metadata.json")).readText()
        val streams = DailymotionParser.parseMetadata(payload, "ENG • SUB")
        assertEquals("ENG • SUB • Auto HLS", streams[0].quality)
        assertEquals("ENG • SUB • 720p", streams[1].quality)
    }

    @Test
    fun parseMetadataDropsUnsafeAndNonMediaUrls() {
        val payload = """
            {"qualities":{
              "auto":[{"url":"javascript:alert(1)"},{"url":"https://user:pw@cdn.example/a.m3u8"},
                      {"type":"application/x-mpegURL","url":"https://cdn.example/master.m3u8?sig=x%2Fy"}],
              "720":[{"type":"video/mp4","url":"http://cdn.example/720.mp4"},{"url":"https://cdn.example/720.mp4"}],
              "480":[{"type":"text/html","url":"https://cdn.example/page"}]},
             "subtitles":{"data":{"en":{"label":"English","urls":["","file:///etc/passwd","https://cdn.example/en.vtt"]}}}}
        """.trimIndent()
        val streams = DailymotionParser.parseMetadata(payload)
        assertEquals(listOf("Auto HLS", "720p"), streams.map { it.quality })
        assertEquals("https://cdn.example/master.m3u8?sig=x%2Fy", streams[0].url)
        assertEquals("https://cdn.example/720.mp4", streams[1].url)
        assertEquals(listOf("https://cdn.example/en.vtt"), streams[0].subtitles.map { it.url })
    }

    @Test
    fun accessIdsReadEscapedEmbedsShortLinksAndDataAttributes() {
        val html = """
            "src":"https:\/\/geo.dailymotion.com\/player\/x.html?a=1&amp;video=x11111"
            <a href="https://dai.ly/x22222"></a><div data-video='x33333'></div>
        """.trimIndent()
        assertEquals(listOf("x11111", "x22222", "x33333"), DailymotionParser.accessIds(html))
        assertEquals("x11111", DailymotionParser.firstAccessId(html))
    }

    @Test
    fun blankOrNonJsonPayloadYieldsNoStreams() {
        assertTrue(DailymotionParser.parseMetadata("").isEmpty())
        assertTrue(DailymotionParser.parseMetadata("<html>blocked</html>").isEmpty())
    }
}
