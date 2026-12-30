package app.xianstream.extension.all.misterdonghua

import app.xianstream.extension.common.AnimestreamSource

/**
 * Mister Donghua extension for XianStream (libVersion 2.0).
 *
 * Catalog, episode, and Dailymotion playback parsing live in the shared
 * animestream source bundled inside this APK.
 */
class MisterDonghuaSource : AnimestreamSource() {
    override val name: String = "Mister Donghua"
    override val baseUrl: String = "https://misterdonghua.com"
}
