package app.xianstream.extension.all.luciferdonghua

import app.xianstream.extension.common.AnimestreamSource

/**
 * Lucifer Donghua extension for XianStream (libVersion 2.0).
 *
 * Catalog, episode, and Dailymotion playback parsing live in the shared
 * animestream source bundled inside this APK.
 */
class LuciferDonghuaSource : AnimestreamSource() {
    override val name: String = "Lucifer Donghua"
    override val baseUrl: String = "https://luciferdonghua.in"
}
