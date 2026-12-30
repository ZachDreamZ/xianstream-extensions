package app.xianstream.extension.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailymotionParserTest {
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
    fun blankOrNonJsonPayloadYieldsNoStreams() {
        assertTrue(DailymotionParser.parseMetadata("").isEmpty())
        assertTrue(DailymotionParser.parseMetadata("<html>blocked</html>").isEmpty())
    }
}
