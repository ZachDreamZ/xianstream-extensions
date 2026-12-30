package app.xianstream.extension.all.anime4i

import app.xianstream.extension.common.AnimestreamSource

/**
 * Anime4i extension for XianStream (libVersion 2.0).
 *
 * Catalog, episode, and Dailymotion playback parsing live in the shared
 * animestream source bundled inside this APK.
 */
class Anime4iSource : AnimestreamSource() {
    override val name: String = "Anime4i"
    override val baseUrl: String = "https://anime4i.com"
}
