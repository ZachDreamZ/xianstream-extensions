package app.xianstream.extension.common

import okhttp3.Headers

object DailymotionHeaders {
    private const val ORIGIN = "https://www.dailymotion.com"

    // A retry after a CDN 403 must not reuse cached metadata containing the expired URL.
    fun metadata(source: Headers): Headers = playback(source).newBuilder()
        .set("Cache-Control", "no-cache")
        .build()

    /**
     * Headers the Dailymotion CDN needs for playback and offline download (it answers 403
     * without Referer/Origin). Only the User-Agent is carried over, so site cookies and
     * other source headers are never sent to the CDN.
     */
    fun playback(source: Headers): Headers = Headers.Builder()
        .set("User-Agent", source["User-Agent"]?.takeIf { it.isNotBlank() } ?: "XianStream/2.0 (Android)")
        .set("Referer", "$ORIGIN/")
        .set("Origin", ORIGIN)
        .build()
}
