package com.webstream.shared

import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Decides where a page may take the web view, so that adverts cannot lead away from the website.
 *
 * The rule: a page may move within its own site, or within the one the user opened. Another site needs a
 * request by the user, which is one of
 * - a load started by the app, for an address chosen in it. This is never put to the guard;
 * - a server redirect following from what the user asked for, as when a site has moved;
 * - a tap in the page itself, which only counts while the page is [covered] by nothing.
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
    /** Whether the native screens hide the page, so that no tap can have been meant for it. */
    @Volatile
    var covered = true

    /** The address of the main page, set as soon as it is requested. */
    @Volatile
    var page: String? = null

    /** What the user opened last. A sign-in on another site leads back to it. */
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

    /** Whether the page is acting on [onScriptedTap]. Pages may take a moment, for example to fetch something. */
    val isAfterScriptedTap: Boolean get() = click?.let { it.elapsedNow() < TAP_LASTS } == true

    /** Whether the main page may go to [url], for every load that the app did not start itself. */
    fun allows(url: String, isRedirect: Boolean, hasGesture: Boolean): Boolean {
        if (isRedirect) return askedFor || isOwnSite(url)
        val asked = isAskedFor(hasGesture)
        val allowed = isOwnSite(url) || (asked && !covered)
        // A refused load leaves the one before it running.
        if (allowed) askedFor = asked
        return allowed
    }

    /** Whether the page may send a form to [url]. Signing in through another site often does so by script. */
    fun allowsForm(url: String): Boolean {
        if (covered && !isOwnSite(url)) return false
        askedFor = !covered || isAfterScriptedTap
        return true
    }

    /** Whether a new window is worth looking at: its address is not known until later. */
    fun mayOpenWindow(hasGesture: Boolean): Boolean = isAskedFor(hasGesture)

    /**
     * Whether a window from [mayOpenWindow] may open, in place of the page. For another site the user must
     * have tapped a link to it: [tappedLink]. Otherwise it is an advert that waited for any tap.
     */
    fun allowsWindow(url: String, tappedLink: String?): Boolean =
        isOwnSite(url) || (!covered && WebAddress.isWeb(url) && url == tappedLink)

    /** Whether the address belongs to the website being browsed. */
    fun isOwnSite(url: String): Boolean {
        val host = WebAddress.hostOf(url) ?: return false
        return listOfNotNull(page, opened).any { own ->
            WebAddress.hostOf(own)?.let(WebAddress::domainOf) == WebAddress.domainOf(host) ||
                registry.findByUrl(own)?.covers(host) == true
        }
    }

    private fun isAskedFor(hasGesture: Boolean) = if (covered) isAfterScriptedTap else hasGesture

    private companion object {
        val TAP_LASTS = 3.seconds
    }
}
