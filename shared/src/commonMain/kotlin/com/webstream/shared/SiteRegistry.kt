package com.webstream.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Reads and writes the JSON format used for both the built-in list and the user's own sites. */
object SiteCatalog {

    private const val SCHEMA_VERSION = 1

    @Serializable
    private data class Document(val schemaVersion: Int, val sites: List<Site>)

    // Unknown keys are allowed so that older apps can read lists with newer optional fields.
    private val json = Json { ignoreUnknownKeys = true }

    /** Throws [IllegalArgumentException] if the text is not a valid list. */
    @Throws(IllegalArgumentException::class)
    fun parse(text: String): List<Site> {
        val document = json.decodeFromString<Document>(text)
        require(document.schemaVersion == SCHEMA_VERSION) {
            "Unsupported site list version ${document.schemaVersion}"
        }
        return document.sites
    }

    fun serialize(sites: List<Site>): String = json.encodeToString(Document(SCHEMA_VERSION, sites))
}

enum class AddSiteError { INVALID_ADDRESS, NOT_SUPPORTED, ALREADY_ADDED }

/** The outcome of adding a site: exactly one of the two is set. */
data class AddSiteResult(val registry: SiteRegistry?, val error: AddSiteError?)

/** All known sites. Immutable, so it can be read from any thread. */
class SiteRegistry(val builtIn: List<Site>, val added: List<Site>) {

    /** The user's own sites come first, both in lists and when matching. */
    val all: List<Site> = added + builtIn

    fun findByUrl(url: String): Site? {
        val host = WebAddress.hostOf(url) ?: return null
        return all.firstOrNull { it.covers(host) }
    }

    /** Adds a site from what the user typed. A blank [name] falls back to the domain. */
    fun add(address: String, name: String): AddSiteResult {
        val url = WebAddress.normalize(address) ?: return failed(AddSiteError.INVALID_ADDRESS)
        val host = WebAddress.hostOf(url)?.removePrefix("www.")
            ?: return failed(AddSiteError.INVALID_ADDRESS)
        if (UnsupportedSites.matches(url)) return failed(AddSiteError.NOT_SUPPORTED)
        if (added.any { it.id == host }) return failed(AddSiteError.ALREADY_ADDED)
        val typedHost = WebAddress.displayHostOf(url)?.removePrefix("www.") ?: host
        val site = Site(
            id = host,
            name = mapOf(LocalizedText.ANY_LANGUAGE to name.trim().ifEmpty { typedHost }),
            url = url,
            hosts = listOf(host),
        )
        return AddSiteResult(SiteRegistry(builtIn, added + site), null)
    }

    fun remove(site: Site): SiteRegistry = SiteRegistry(builtIn, added - site)

    private fun failed(error: AddSiteError) = AddSiteResult(null, error)
}

/** Major services that are out of scope: they use DRM and have their own apps. */
object UnsupportedSites {

    private val domains = listOf(
        "netflix.com", "youtube.com", "youtu.be", "youtube-nocookie.com", "disneyplus.com",
        "hulu.com", "max.com", "hbomax.com", "primevideo.com", "tv.apple.com",
        "paramountplus.com", "peacocktv.com",
    )

    fun matches(url: String): Boolean {
        val host = WebAddress.hostOf(url) ?: return false
        return domains.any { WebAddress.isSameOrSubdomain(host, it) }
    }
}
