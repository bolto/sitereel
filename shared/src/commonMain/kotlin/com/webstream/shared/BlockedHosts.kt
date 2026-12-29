package com.webstream.shared

/**
 * Advertising and tracking hosts whose requests are not made. [source] is the text of blocked_hosts.txt:
 * one domain per line, subdomains included, with # starting a comment. Immutable, so it can be read from
 * any thread.
 */
class BlockedHosts(source: String) {

    private val domains: Set<String> = source.lineSequence()
        .map { it.substringBefore('#').trim().lowercase() }
        .filter { it.isNotEmpty() }
        .toHashSet()

    /**
     * Whether to drop a request made by a page. Not for the main page itself. What belongs to the website
     * being browsed is kept, and so is a stream that the rules of [site] name.
     */
    fun blocks(url: String, site: Site?, guard: NavigationGuard): Boolean =
        contains(url) && !guard.isOwnSite(url) && site?.typeOf(url) == null

    /** Looks up the host and each domain above it, so the length of the list does not matter. */
    fun contains(url: String): Boolean {
        var name = WebAddress.hostOf(url) ?: return false
        while (true) {
            if (name in domains) return true
            val dot = name.indexOf('.')
            if (dot < 0) return false
            name = name.substring(dot + 1)
        }
    }
}
