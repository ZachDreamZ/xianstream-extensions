package app.xianstream.extension.all.donghuastream

import app.xianstream.extension.common.AnimestreamSource

/**
 * DonghuaStream extension for XianStream (libVersion 2.0).
 *
 * Catalog, episode, and Dailymotion playback parsing live in the shared
 * animestream source bundled inside this APK.
 */
class DonghuaStreamSource : AnimestreamSource() {
    override val name: String = "DonghuaStream"
    override val baseUrl: String = "https://donghuastream.org"
}
