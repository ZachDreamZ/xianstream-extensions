package app.xianstream.extension.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimestreamParserTest {
    @Test
    fun rootSeriesCardsAreOptInAndExcludeEpisodesAndExternalLinks() {
        val base = "https://animexin.dev"
        val html = """
            <a href="$base/wu-dong-qian-kun/" itemprop="url" title="Martial Universe" class="tip" rel="2393">
            <a href="/1st-kiss/" itemprop="url" title="1st kiss" class="tip" rel="35149">
            <a href="/1st-kiss-episode-16-english-sub/" itemprop="url" title="Episode 16" class="tip">
            <a href="/news/" itemprop="url" title="News">
            <a href="https://other.example/show/" itemprop="url" title="External" class="tip">
            <a href="/anime/" itemprop="url" title="Archive" class="tip">
        """.trimIndent()
        assertEquals(
            listOf("/wu-dong-qian-kun/", "/1st-kiss/"),
            AnimestreamParser.parseCards(html, base, rootSeriesCards = true).map { it.url },
        )
        assertEquals(listOf("/anime/"), AnimestreamParser.parseCards(html, base).map { it.url })
    }

    @Test
    fun episodeLabelsRespectSourceFields() {
        assertEquals("25", EpisodeLabels.number("25 (Good Sub)(4K)+(Download Link)", "", ""))
        assertEquals("16", EpisodeLabels.number("16 [4K]", "", ""))
        assertEquals("02 & 03", EpisodeLabels.number("02 & 03", "02", ""))
        assertEquals("Episode 02 & 03", EpisodeLabels.name("", "02 & 03"))
        assertEquals("Episode 74", EpisodeLabels.name("Episode 74", "74"))
        assertEquals("Episode 3 English Subtitles", EpisodeLabels.name("Episode 3 English Subtitles", "3"))
        assertEquals("290", EpisodeLabels.number("", "", "Perfect World Episode 290 English Subtitles"))
        assertEquals("28", EpisodeLabels.number("", "", "Ep 28 ・ April 19, 2026"))
        assertEquals("Episode 7", EpisodeLabels.name("null", "7"))
        assertEquals("Episode 7 — Reunion", EpisodeLabels.name("Reunion", "7"))
    }

    @Test
    fun emptyLinkDoesNotBorrowNextEpisodeOrUseSeasonAsEpisode() {
        val slug = "a-will-eternal-season-4"
        val html = """
            <a href="$baseUrl/$slug-episode-25/"><div class="epl-title">​</div></a>
            <a href="$baseUrl/$slug-episode-24/">
              <div class="epl-title">A Will Eternal Season 4</div>
              <div class="epl-date">December 22, 2026</div>
            </a>
        """.trimIndent()
        val episodes = AnimestreamParser.parseEpisodes(html, "/anime/$slug/", baseUrl)
        assertEquals(listOf(25f, 24f), episodes.map { it.chapterNumber })
        assertEquals("Episode 25", episodes.first().name)
        assertEquals(0L, episodes.first().dateUpload)
        assertTrue(episodes.last().name.startsWith("Episode 24"))
        assertTrue(episodes.last().dateUpload > 0)
    }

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
