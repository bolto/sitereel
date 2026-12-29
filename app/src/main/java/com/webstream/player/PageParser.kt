package com.webstream.player

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Presentation
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.webstream.shared.DetectedStream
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
class PageParser(activity: Activity, private val registry: SiteRegistry, private val listener: Listener) {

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
        fun onUnsupported(url: String)
        fun onCrashed()
    }

    private val main = Handler(Looper.getMainLooper())

    // Pages only fill in, and load their pictures, while they are drawn. This gives them somewhere to draw.
    private val frames = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 2).apply {
        setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, main)
    }
    private val display = activity.getSystemService(DisplayManager::class.java).createVirtualDisplay(
        "page-parser", WIDTH, HEIGHT, DENSITY, frames.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
    )
    private val surface = Presentation(activity, display.display)
    private val web = WebView(surface.context)

    /** The known site being read, whose rules apply. Also read by the engine's background threads. */
    @Volatile
    var site: Site? = null
        private set

    val userAgent: String = web.settings.userAgentString
    val isLoaded get() = web.progress == 100
    val canGoBack get() = web.canGoBack()

    init {
        setUp()
        surface.window?.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        )
        surface.setContentView(web)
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
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            // Lets pages ask for their stream by themselves, which reveals its address.
            mediaPlaybackRequiresUserGesture = false
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) WebViewCompat.setAudioMuted(web, true)
        // Embedded players are often hosted on another domain and need their own cookies.
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = Client()
        web.webChromeClient = Chrome()
    }

    fun load(url: String) = web.loadUrl(url)

    fun reload() = web.reload()

    fun goBack() = web.goBack()

    fun run(script: String, onResult: ((String?) -> Unit)? = null) = web.evaluateJavascript(script, onResult)

    /** The cookies the site gave for this address, for the app's player to send. */
    fun cookiesFor(url: String): String? = CookieManager.getInstance().getCookie(url)

    fun pause() = web.onPause()

    fun resume() = web.onResume()

    fun save(state: Bundle) {
        web.saveState(state)
    }

    fun restore(state: Bundle): Boolean = web.restoreState(state) != null

    fun close() {
        surface.dismiss()
        web.destroy()
        display.release()
        frames.close()
    }

    private inner class Client : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            // Drop intent:, market: and similar links, which adverts use to launch other apps.
            if (!WebAddress.isWeb(url)) return true
            if (!request.isForMainFrame) return false
            if (UnsupportedSites.matches(url)) {
                listener.onUnsupported(url)
                return true
            }
            // Scripts may not take the parser to another site. A site's own redirects may.
            val here = view.url
            return !request.isRedirect && here != null && !isSameSite(url, here)
        }

        /** Called on a background thread for every request. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            if (request.isForMainFrame) {
                site = registry.findByUrl(url)
                // Told here, as onPageStarted can come after the new page's first streams.
                main.post(listener::onPageRequested)
                // Never a stream itself, though it may look like one: Wikimedia's pages end in ".webm".
                return null
            }
            val stream = StreamDetector.detect(url, request.requestHeaders, site) ?: return null
            main.post { listener.onStreamFound(stream) }
            // Only the address is wanted. The app's own player is the one to load the video.
            return WebResourceResponse("text/plain", "utf-8", 403, "Not played here", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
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

    private fun isSameSite(one: String, other: String): Boolean {
        val a = WebAddress.hostOf(one)?.removePrefix("www.") ?: return false
        val b = WebAddress.hostOf(other)?.removePrefix("www.") ?: return false
        return WebAddress.isSameOrSubdomain(a, b) || WebAddress.isSameOrSubdomain(b, a)
    }

    private companion object {
        /** The size of a phone, so that sites give their mobile page, sharp enough for its pictures. */
        const val WIDTH = 824
        const val HEIGHT = 1800
        const val DENSITY = 320
    }
}
