package com.webstream.shared

data class DetectedStream(
    val url: String,
    val type: StreamType,
    /** Headers to send when requesting the stream. Cookies are left to the platform. */
    val headers: Map<String, String>,
) {
    /** Host and file name, readable even when the name is percent-encoded Chinese. */
    val displayName: String
        get() {
            val path = url.substringBefore('#').substringBefore('?').substringAfter("://")
            val tail = path.split('/').drop(1).takeLast(2).joinToString("/") { WebAddress.percentDecode(it) }
            return "${WebAddress.hostOf(url)}/$tail"
        }
}

/** Recognises playable video among the requests a web page makes. */
object StreamDetector {

    private val fileExtensions = setOf("mp4", "m4v", "webm", "mkv", "mov", "flv")

    /** Headers the player must repeat, since video hosts often check where a request came from. */
    private val forwardedHeaders = setOf("referer", "origin", "user-agent")

    /** [site] is the website being browsed, if known; its rules are applied before the general ones. */
    fun detect(url: String, requestHeaders: Map<String, String>, site: Site?): DetectedStream? {
        if (!WebAddress.isWeb(url)) return null
        val type = site?.typeOf(url) ?: typeByExtension(url) ?: return null
        if (site?.ignores(url) == true) return null
        val replaced = site?.headers.orEmpty()
        val replacedNames = replaced.keys.map { it.lowercase() }
        val kept = requestHeaders.filterKeys {
            it.lowercase() in forwardedHeaders && it.lowercase() !in replacedNames
        }
        return DetectedStream(url, type, kept + replaced)
    }

    /** For an address taken from a page's video element, which is a video whatever it looks like. */
    fun fromPlayer(url: String, requestHeaders: Map<String, String>, site: Site?): DetectedStream? =
        detect(url, requestHeaders, site)
            ?: if (!WebAddress.isWeb(url) || site?.ignores(url) == true) null
            else DetectedStream(url, StreamType.FILE, requestHeaders + site?.headers.orEmpty())

    /**
     * Looks only at the URL path, so a page address that merely carries a video URL in its query
     * is not mistaken for the video. HLS and DASH segments (.ts, .m4s) are ignored.
     */
    private fun typeByExtension(url: String): StreamType? {
        val path = url.substringBefore('#').substringBefore('?')
            .substringAfter("://").substringAfter('/', "")
        return when (path.substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
            "m3u8" -> StreamType.HLS
            "mpd" -> StreamType.DASH
            in fileExtensions -> StreamType.FILE
            else -> null
        }
    }
}
