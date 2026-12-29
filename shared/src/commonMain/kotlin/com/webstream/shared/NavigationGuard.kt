package com.webstream.shared

import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Decides where a page that is being read may lead, so that adverts cannot take the parser away from the
 * website. The page is never shown, so no tap can be meant for it.
 *
 * The rule: a page may move within its own site, or within the one the user opened. Another site needs a
 * request by the user, which is one of
 * - a load started by the app, for an address chosen in it. This is never put to the guard;
 * - a server redirect following from what the user asked for, as when a site has moved.
 *
 * A tap on a native entry that the page handles by script may only lead within the site, because
 * adverts wait for just such a click. If the server then redirects elsewhere, that is followed.
 *
 * May be used from any thread.
 */
class NavigationGuard(
    private val registry: SiteRegistry,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    /** The address of the main page, set as soon as it is requested. */
    @Volatile
    var page: String? = null

    /** What the user opened last. */
    @Volatile
    private var opened: String? = null

    /** Whether the latest load is one the user asked for, which its redirects then are too. */
    @Volatile
    private var askedFor = false

    @Volatile
    private var click: TimeMark? = null

    /** The app is about to load an address the user chose. */
    fun onOpened(url: String) {
        opened = url
        askedFor = true
    }

    /** The app is about to load something else for the user, such as the previous page. */
    fun onAppLoad() {
        askedFor = true
    }

    /** The app is about to run a script that may leave the page, for something the user tapped. */
    fun onScriptedTap() {
        click = clock.markNow()
    }

    /** Whether the main page may go to [url], for every load that the app did not start itself. */
    fun allows(url: String, isRedirect: Boolean): Boolean {
        if (isRedirect) return askedFor || isOwnSite(url)
        if (!isOwnSite(url)) return false // Leaves the load before it running.
        askedFor = isAfterScriptedTap()
        return true
    }

    /** Whether the address belongs to the website being browsed. */
    fun isOwnSite(url: String): Boolean {
        val host = WebAddress.hostOf(url) ?: return false
        return listOfNotNull(page, opened).any { own ->
            WebAddress.hostOf(own)?.let(WebAddress::domainOf) == WebAddress.domainOf(host) ||
                registry.findByUrl(own)?.covers(host) == true
        }
    }

    /** Pages may take a moment to act on a tap, for example to fetch something. */
    private fun isAfterScriptedTap() = click?.let { it.elapsedNow() < TAP_LASTS } == true

    private companion object {
        val TAP_LASTS = 3.seconds
    }
}
