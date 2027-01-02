package com.webstream.player

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.webstream.shared.BlockedHosts
import com.webstream.shared.DetectedStream
import com.webstream.shared.NavigationGuard
import com.webstream.shared.Site
import com.webstream.shared.SiteRegistry
import com.webstream.shared.StreamDetector
import com.webstream.shared.UnsupportedSites
import com.webstream.shared.WebAddress
import java.io.ByteArrayInputStream

/**
 * Loads web pages only to read them. This is the one place that uses a browser engine, which many
 * sites need because their pages are built by script. It is never part of the app's screens: it draws
 * to a private display that nobody sees, shows no dialogs or windows, and is refused every video
 * stream, whose address goes to the app's own player instead.
 */
class PageParser(
    activity: Activity,
    private val registry: SiteRegistry,
    private val listener: Listener,
    /** Whether to ask for a site's page for computers, rather than the one for phones. Needs [canBeComputer]. */
    private val forComputer: Boolean = false,
) {

    /** All called on the main thread. */
    interface Listener {
        /** A page was asked for. Streams reported from now on belong to it. */
        fun onPageRequested()
        fun onPageStarted(url: String)
        /** The page changed its address by script, without loading another. */
        fun onAddressChanged(url: String)
        fun onStreamFound(stream: DetectedStream)
        fun onProgress(percent: Int)
        fun onFailed(reason: String)
        /** The page that was requested will not come, so the one before it stays. */
        fun onStayed()
        fun onUnsupported(url: String)
        fun onCrashed()
    }

    private val guard = NavigationGuard(registry)
    private val blockedHosts =
        BlockedHosts(activity.assets.open("blocked_hosts.txt").bufferedReader().use { it.readText() })
    private val main = Handler(Looper.getMainLooper())

    private val width = if (forComputer) 1280 else WIDTH
    private val height = if (forComputer) 900 else HEIGHT
    private val density = if (forComputer) 160 else DENSITY
    // Pages only fill in, and load their pictures, while they are drawn. This gives them somewhere to draw.
    private val frames = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).apply {
        setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, main)
    }
    private val display = activity.getSystemService(DisplayManager::class.java).createVirtualDisplay(
        "page-parser", width, height, density, frames.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
    )
    private val surface = Presentation(activity, display.display)
    private val web = WebView(surface.context).apply {
        // Apart from the pages for phones: many sites have both at one address, so one cache would mix them up.
        if (forComputer) WebViewCompat.setProfile(this, "computer")
    }

    /** The known site being read, whose rules apply. Also read by the engine's background threads. */
    @Volatile
    var site: Site? = null
        private set

    val userAgent: String = web.settings.userAgentString.let {
        if (!forComputer) it
        else it.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace("Version/4.0 ", "").replace(" Mobile", "")
    }
    val isLoaded get() = web.progress == 100
    // The engine's own way back skips pages that were left without a touch, and the parser never touches any.
    val canGoBack get() = web.copyBackForwardList().currentIndex > 0

    init {
        setUp()
        if (forComputer) presentAsComputer()
        surface.window?.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        )
        surface.setContentView(FewFrames(surface.context).apply { addView(web) })
        surface.show()
    }

    @SuppressLint("SetJavaScriptEnabled") // Many sites build their pages by script.
    private fun setUp() {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // Without windows of its own, a page that opens one goes there itself, if the guard lets it.
            // Some sites open their videos that way.
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            // Lets pages ask for their stream by themselves, which reveals its address.
            mediaPlaybackRequiresUserGesture = false
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) WebViewCompat.setAudioMuted(web, true)
        // Embedded players are often hosted on another domain and need their own cookies.
        if (!forComputer) CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = Client()
        web.webChromeClient = Chrome()
    }

    /** As browsers do for "desktop site". Websites tell by the name of the browser or by the newer hints. */
    private fun presentAsComputer() {
        web.settings.userAgentString = userAgent
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
        val hints = UserAgentMetadata.Builder(WebSettingsCompat.getUserAgentMetadata(web.settings))
            .setMobile(false).setPlatform("Linux").setPlatformVersion("").setModel("").setArchitecture("x86").build()
        WebSettingsCompat.setUserAgentMetadata(web.settings, hints)
    }

    /** With [anew], as [refresh] does. */
    fun load(url: String, anew: Boolean = false) {
        web.settings.cacheMode = if (anew) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        wake()
        guard.onOpened(url)
        web.loadUrl(url)
    }

    /**
     * Loads the page again, or [script] goes to another in its place. All is fetched from the website until something
     * else is loaded: a mere reload would take the lists that a page fetches from the engine's cache.
     */
    fun refresh(script: String? = null) {
        web.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        wake()
        guard.onAppLoad()
        if (script != null) run(script) else web.reload()
    }

    fun goBack() {
        web.settings.cacheMode = WebSettings.LOAD_DEFAULT
        wake()
        guard.onAppLoad()
        run("history.go(-1)")
    }

    /** Runs a script that opens something the user chose, which the page may do in any way it likes. */
    fun runTap(script: String, onResult: ((String?) -> Unit)? = null) {
        wake()
        guard.onScriptedTap()
        run(script, onResult)
    }

    fun isBlocked(url: String): Boolean = blockedHosts.blocks(url, site, guard)

    fun run(script: String, onResult: ((String?) -> Unit)? = null) = web.evaluateJavascript(script, onResult)

    /** The cookies the site gave for this address, for the app's player to send. */
    fun cookiesFor(url: String): String? = CookieManager.getInstance().getCookie(url)

    private var isResting = false
    private var isPaused = false

    /**
     * Stops the page's animations and drawing, which cost as much as if it were seen. It can still be read.
     * Lasts until [wake], or until something is opened.
     */
    fun rest() {
        if (isResting) return
        isResting = true
        web.onPause()
    }

    fun wake() {
        if (!isResting) return
        isResting = false
        if (!isPaused) web.onResume()
    }

    fun pause() {
        isPaused = true
        web.onPause()
    }

    fun resume() {
        isPaused = false
        if (!isResting) web.onResume()
    }

    fun save(state: Bundle) {
        web.saveState(state)
    }

    /** [opened] is the address that the user chose at first. */
    fun restore(state: Bundle, opened: String): Boolean {
        guard.onOpened(opened)
        return web.restoreState(state) != null
    }

    fun close() {
        surface.dismiss()
        web.destroy()
        display.release()
        frames.close()
    }

    /**
     * Draws the page only a few times a second. That is enough for it to fill in, and the thread that
     * draws it is the one that draws the app's own screen, which would stutter otherwise.
     */
    private class FewFrames(context: Context) : FrameLayout(context) {
        private var isDue = false

        override fun onDescendantInvalidated(child: View, target: View) {
            if (isDue) return
            isDue = true
            postDelayed({
                isDue = false
                super.onDescendantInvalidated(child, target)
            }, FRAME_MS)
        }
    }

    private inner class Client : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            // Drop intent:, market: and similar links, which adverts use to launch other apps.
            if (!WebAddress.isWeb(url)) return true
            if (!request.isForMainFrame) return false
            val allowed = guard.allows(url, request.isRedirect)
            if (allowed && !UnsupportedSites.matches(url)) return false
            if (allowed) listener.onUnsupported(url)
            // Any other refused load has not replaced the one before it.
            if (request.isRedirect) stay(view.url)
            return true
        }

        private fun stay(url: String?) {
            main.post { // After what shouldInterceptRequest has posted for the page that will not come.
                guard.page = url
                site = url?.let(registry::findByUrl)
                listener.onStayed()
            }
        }

        /** Called on a background thread for every request, except those that follow from a redirect. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            if (request.isForMainFrame) {
                guard.page = url
                site = registry.findByUrl(url)
                // Told here, as onPageStarted can come after the new page's first streams.
                main.post(listener::onPageRequested)
                // Never a stream itself, though it may look like one: some sites' pages end in ".webm".
                return null
            }
            if (isBlocked(url)) return emptyResponse(200, "OK")
            val stream = StreamDetector.detect(url, request.requestHeaders, site) ?: return null
            main.post { listener.onStreamFound(stream) }
            // Only the address is wanted. The app's own player is the one to load the video.
            return emptyResponse(403, "Not played here")
        }

        private fun emptyResponse(status: Int, reason: String) =
            WebResourceResponse("text/plain", "utf-8", status, reason, emptyMap(), ByteArrayInputStream(ByteArray(0)))

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            guard.page = url
            site = registry.findByUrl(url) // Covers redirects.
            listener.onPageStarted(url)
        }

        /** The page crashed or ran out of memory. Without this the whole app would be closed. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            listener.onCrashed()
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
            if (request.isForMainFrame) listener.onFailed(failure.description.toString())
        }

        /** Also called when a single-page site changes the address without loading a page. */
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) =
            listener.onAddressChanged(url)
    }

    /** Answers the page's dialogs at once, so that none is ever shown over the app. */
    private inner class Chrome : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) = listener.onProgress(newProgress)

        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
            result.confirm()
            return true
        }

        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsPrompt(
            view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult
        ): Boolean {
            result.cancel()
            return true
        }

        override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean {
            result.confirm()
            return true
        }
    }

    companion object {
        val canBeComputer get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

        /** The size of a phone, so that sites give their mobile page, sharp enough for its pictures. */
        private const val WIDTH = 824
        private const val HEIGHT = 1800
        private const val DENSITY = 320

        private const val FRAME_MS = 120L
    }
}
