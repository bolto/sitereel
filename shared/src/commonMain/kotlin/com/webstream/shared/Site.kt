package com.webstream.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * A website, described entirely by data so that adding one needs no code on any platform.
 * Only [id], [name], [url] and [hosts] are required; most sites need nothing more.
 */
@Serializable
data class Site(
    val id: String,
    /** Display name by language tag, such as "en", "zh-Hans" or "zh-Hant". */
    val name: Map<String, String>,
    /** The page to open first. */
    val url: String,
    /** Domains this entry covers, subdomains included. */
    val hosts: List<String>,
    /** Extra ways to recognise streams whose URL has no usual extension. The first match wins. */
    val streamRules: List<StreamRule> = emptyList(),
    /** Regular expressions for stream URLs to leave out, such as adverts. */
    val ignore: List<String> = emptyList(),
    /** Headers to send when playing, replacing those of the page. */
    val headers: Map<String, String> = emptyMap(),
    /** CSS selector for the menus, for sites where they are not found automatically. */
    val menuSelector: String? = null,
    /** CSS selector for the search box, for sites where it is not found automatically. */
    val searchSelector: String? = null,
    /** Address of the search results, with "{query}" for the text. Used instead of the search box. */
    val searchUrl: String? = null,
) {
    // Compiled once, and early, so that a mistake in a pattern shows up when the site is loaded.
    @Transient
    private val compiledRules = streamRules.map { Regex(it.pattern) to it.type }

    @Transient
    private val compiledIgnore = ignore.map { Regex(it) }

    init {
        require(name.isNotEmpty()) { "Site $id has no name" }
        require(hosts.isNotEmpty()) { "Site $id has no hosts" }
    }

    fun covers(host: String): Boolean =
        hosts.any { WebAddress.isSameOrSubdomain(host, WebAddress.toAscii(it)) }

    fun nameFor(languageTag: String): String = LocalizedText.pick(name, languageTag)

    /** The results page for [query], or null if the page's own search box should be used. */
    fun searchUrlFor(query: String): String? =
        searchUrl?.replace("{query}", WebAddress.percentEncode(query))

    internal fun ignores(url: String): Boolean = compiledIgnore.any { it.containsMatchIn(url) }

    internal fun typeOf(url: String): StreamType? =
        compiledRules.firstOrNull { (pattern, _) -> pattern.containsMatchIn(url) }?.second
}

@Serializable
data class StreamRule(
    /** Regular expression searched for in the whole request URL. */
    val pattern: String,
    val type: StreamType,
)

@Serializable
enum class StreamType(val label: String, val mimeType: String?) {
    @SerialName("hls")
    HLS("HLS", "application/x-mpegURL"),

    @SerialName("dash")
    DASH("DASH", "application/dash+xml"),

    /** A single media file. The player works out the container from its content. */
    @SerialName("file")
    FILE("File", null),
}
