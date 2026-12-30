package app.xianstream.extension.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimestreamParserTest {
    private val baseUrl = "https://anime4i.com"

    @Test
    fun parseCardsReadsUniqueSeriesFromListingFixture() {
        val cards = AnimestreamParser.parseCards(fixture("animestream-listing.html"), baseUrl)
        assertEquals(2, cards.size)
        assertEquals("/anime/renegade-immortal/", cards[0].url)
        assertEquals("Renegade Immortal", cards[0].title)
        assertEquals("https://cdn.example/renegade.jpg", cards[0].thumbnailUrl)
        assertEquals("/anime/battle-through-the-heavens/", cards[1].url)
        assertTrue(AnimestreamParser.NEXT_LINK.containsMatchIn(fixture("animestream-listing.html")))
    }

    @Test
    fun parseDetailsAndEpisodesFromSeriesFixture() {
        val html = fixture("animestream-details.html")
        val details = AnimestreamParser.parseDetails(
            html = html,
            fallbackTitle = "Fallback",
            fallbackThumbnail = null,
            fallbackAuthor = null,
            fallbackGenre = null,
            fallbackDescription = null,
        )
        assertEquals("Renegade Immortal", details.title)
        assertEquals("https://cdn.example/renegade-cover.jpg", details.thumbnailUrl)
        assertEquals(AnimestreamParser.STATUS_ONGOING, details.status)
        assertEquals("Build Dream", details.author)
        assertEquals("Action, Fantasy", details.genre)
        assertTrue(details.description.contains("Wang Lin walks the path of cultivation."))

        val episodes = AnimestreamParser.parseEpisodes(html, "/anime/renegade-immortal/", baseUrl)
        assertEquals(listOf("Episode 12", "Episode 11", "Episode 10"), episodes.map { it.name })
        assertEquals(listOf(12f, 11f, 10f), episodes.map { it.chapterNumber })
        assertEquals("/renegade-immortal-episode-12/", episodes[0].url)
        assertTrue(episodes[0].dateUpload > 0L)
    }

    @Test
    fun episodeFixtureYieldsDailymotionIdsAndSortedEmbeds() {
        val html = fixture("animestream-episode.html")
        val expanded = AnimestreamParser.expandedHtml(html)
        val ids = DailymotionParser.accessIds(expanded)
        assertEquals(listOf("x8abcde", "x8mirror"), ids)

        val embeds = AnimestreamParser.embedUrls(html)
        assertEquals("https://www.dailymotion.com/embed/video/x8abcde", embeds[0])
        assertTrue(embeds.any { it.contains("dailymotion.com/embed/video/x8mirror") })
        assertTrue(embeds.none { it.contains("googlesyndication") })
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader!!.getResource("fixtures/$name")).readText()
}
