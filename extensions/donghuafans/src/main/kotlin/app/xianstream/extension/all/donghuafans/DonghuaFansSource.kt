package app.xianstream.extension.all.donghuafans

import app.xianstream.extension.common.AnimestreamSource

/**
 * DonghuaFans extension for XianStream (libVersion 2.0).
 *
 * Catalog, episode, and Dailymotion playback parsing live in the shared
 * animestream source bundled inside this APK.
 */
class DonghuaFansSource : AnimestreamSource() {
    override val name: String = "DonghuaFans"
    override val baseUrl: String = "https://donghuafans.com"
}
