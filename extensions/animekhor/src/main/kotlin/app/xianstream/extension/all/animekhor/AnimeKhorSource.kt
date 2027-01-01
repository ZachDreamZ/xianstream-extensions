package app.xianstream.extension.all.animekhor

import app.xianstream.extension.common.AnimestreamSource

/**
 * AnimeKhor extension for XianStream (libVersion 2.0).
 *
 * Catalog, episode, and Dailymotion playback parsing live in the shared
 * animestream source bundled inside this APK.
 */
class AnimeKhorSource : AnimestreamSource() {
    override val name: String = "AnimeKhor"
    override val baseUrl: String = "https://animekhor.org"
}
