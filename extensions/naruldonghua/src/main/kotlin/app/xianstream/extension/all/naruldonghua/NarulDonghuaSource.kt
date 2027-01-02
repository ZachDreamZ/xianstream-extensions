package app.xianstream.extension.all.naruldonghua

import app.xianstream.extension.common.AnimestreamSource

/**
 * Narul Donghua extension for XianStream (libVersion 2.0).
 *
 * Catalog, episode, and Dailymotion playback parsing live in the shared
 * animestream source bundled inside this APK.
 */
class NarulDonghuaSource : AnimestreamSource() {
    override val rootSeriesCards = true
    override val name: String = "Narul Donghua"
    override val baseUrl: String = "https://naruldonghua.com"
}
