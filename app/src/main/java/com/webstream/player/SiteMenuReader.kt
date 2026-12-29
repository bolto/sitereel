package com.webstream.player

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.webstream.shared.DetectedStream
import com.webstream.shared.PageTools
import com.webstream.shared.SiteMenu
import com.webstream.shared.SiteRegistry

/**
 * Reads a website's whole menu from the version of its [start] page that is made for computers. The one
 * for phones, which the lists come from, often leaves out the entries below each heading.
 *
 * Entries that work by script have no address in the page. [resolve] finds it by clicking the entry there
 * and seeing where that leads. The page is only loaded when first needed, and is never shown.
 */
class SiteMenuReader(
    private val activity: Activity,
    private val registry: SiteRegistry,
    private val tools: PageTools,
    private val start: String,
) : PageParser.Listener {

    private class Request(val path: List<String>, val onResult: (String?) -> Unit)

    private val handler = Handler(Looper.getMainLooper())
    private var parser: PageParser? = null
    private var onMenu: ((SiteMenu?) -> Unit)? = null

    /** What to click once the menu is there, and what has been clicked. */
    private var waiting: Request? = null
    private var clicked: Request? = null
    private var deadline = 0L
    private var isPolling = false
    private var lastCount = 0
    private var hasLeft = false

    /** Gives null if the page has no menu with submenus. */
    fun read(onResult: (SiteMenu?) -> Unit) {
        if (!PageParser.canBeComputer) return onResult(null)
        onMenu = onResult
        poll()
    }

    /** Gives null if the entry leads nowhere. A later call replaces one that is still under way. */
    fun resolve(path: List<String>, onResult: (String?) -> Unit) {
        if (!PageParser.canBeComputer) return onResult(null)
        waiting = Request(path, onResult)
        if (clicked == null) poll()
    }

    fun cancel() {
        waiting = null
        if (clicked != null) finish(null, tell = false)
    }

    fun pause() {
        parser?.pause()
    }

    fun resume() {
        parser?.resume()
    }

    fun close() {
        handler.removeCallbacksAndMessages(null)
        parser?.close()
        parser = null
    }

    private fun poll() {
        deadline = SystemClock.uptimeMillis() + LOAD_MS
        if (parser == null || hasLeft) load()
        if (isPolling) return
        isPolling = true
        parser?.wake()
        handler.post(check)
    }

    private fun load() {
        handler.removeCallbacks(goBack)
        hasLeft = false
        lastCount = 0
        parser = (parser ?: PageParser(activity, registry, this, forComputer = true)).also { it.load(start) }
        handler.removeCallbacks(rest)
        handler.postDelayed(rest, LOAD_MS)
    }

    /** Between uses the page would only take time from the one that is shown. */
    private val rest = Runnable { if (!isPolling && clicked == null) parser?.rest() }

    private val goBack = Runnable(::load)

    private val check: Runnable = Runnable {
        val page = parser ?: return@Runnable
        page.run(tools.menuScript(page.site)) { result ->
            if (parser !== page) return@run
            val menu = SiteMenu(tools.parseMenu(result), System.currentTimeMillis())
            val count = menu.entries.sumOf { 1 + it.children.size }
            // Read twice alike, as a menu may still be filling in.
            val isReady = menu.hasSubmenus && count == lastCount
            lastCount = count
            val late = SystemClock.uptimeMillis() > deadline
            if (!isReady && !late) {
                handler.postDelayed(check, POLL_MS)
                return@run
            }
            isPolling = false
            onMenu?.let {
                onMenu = null
                it(menu.takeIf { isReady })
            }
            waiting?.let {
                waiting = null
                if (isReady) click(page, menu, it) else it.onResult(null)
            }
            rest.run()
        }
    }

    private fun click(page: PageParser, menu: SiteMenu, request: Request) {
        val entry = menu.find(request.path) ?: return request.onResult(null)
        entry.url?.let { return request.onResult(it) }
        clicked = request
        page.runTap(tools.clickScript(entry))
        handler.postDelayed(giveUp, CLICK_MS)
    }

    private val giveUp = Runnable { finish(null) }

    /** Tells the address and returns to the page with the menu, for the next entry. */
    private fun finish(url: String?, tell: Boolean = true) {
        handler.removeCallbacks(giveUp)
        val request = clicked ?: return
        clicked = null
        if (url != null) {
            // Not at once, to leave the network to the page that the app is about to show.
            hasLeft = true
            handler.postDelayed(goBack, RETURN_MS)
        }
        if (tell) request.onResult(url)
        if (waiting != null) poll()
    }

    private fun onWentTo(url: String) {
        if (clicked != null && !SiteMenu.isSamePage(url, start)) finish(url)
    }

    override fun onPageStarted(url: String) = onWentTo(url)
    override fun onAddressChanged(url: String) = onWentTo(url)
    override fun onCrashed() {
        close() // Its engine is gone. The next use starts another.
        isPolling = false
        onMenu?.invoke(null)
        onMenu = null
        listOfNotNull(clicked, waiting).forEach { it.onResult(null) }
        clicked = null
        waiting = null
    }

    override fun onPageRequested() = Unit
    override fun onStreamFound(stream: DetectedStream) = Unit
    override fun onProgress(percent: Int) = Unit
    override fun onFailed(reason: String) = Unit
    override fun onStayed() = Unit
    override fun onUnsupported(url: String) = Unit

    private companion object {
        const val LOAD_MS = 15_000L
        const val POLL_MS = 400L
        const val CLICK_MS = 3_000L
        const val RETURN_MS = 2_000L
    }
}
