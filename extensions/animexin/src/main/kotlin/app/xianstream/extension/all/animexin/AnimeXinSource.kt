package app.xianstream.extension.all.animexin

import app.xianstream.extension.common.AnimestreamSource

/**
 * AnimeXin extension for XianStream (libVersion 2.0).
 *
 * Catalog, episode, and Dailymotion playback parsing live in the shared
 * animestream source bundled inside this APK.
 */
class AnimeXinSource : AnimestreamSource() {
    override val rootSeriesCards = true
    override val name: String = "AnimeXin"
    override val baseUrl: String = "https://animexin.dev"
}
