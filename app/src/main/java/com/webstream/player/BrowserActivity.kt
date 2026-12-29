package com.webstream.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.webstream.shared.DetectedStream
import com.webstream.shared.MenuEntry
import com.webstream.shared.PageContent
import com.webstream.shared.PageLink
import com.webstream.shared.PageTools
import com.webstream.shared.Site
import com.webstream.shared.SiteRegistry
import com.webstream.shared.StreamDetector
import com.webstream.shared.StreamType
import com.webstream.shared.UnsupportedSites
import com.webstream.shared.WebAddress

/**
 * Shows a website's videos, menus and search natively, and plays its streams in [PlayerActivity].
 * The website itself runs in a web view underneath, which can be shown for signing in or for
 * pages that cannot be read.
 */
class BrowserActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var address: EditText
    private lateinit var progress: ProgressBar
    private lateinit var play: ExtendedFloatingActionButton
    private lateinit var browser: View
    private lateinit var fullscreen: FrameLayout

    private lateinit var title: TextView
    private lateinit var content: View
    private lateinit var categories: ChipGroup
    private lateinit var loading: View
    private lateinit var empty: View
    private lateinit var emptyText: TextView
    private lateinit var emptyIcon: ImageView
    private lateinit var list: RecyclerView

    private val videosAdapter = VideosAdapter(::imageHeaders, { list.post(::layOutCards) }) { openVideo(it) }
    private val watchAdapter =
        WatchAdapter(::imageHeaders, ::playOrFind, ::chooseStream, { showWebPage(true) }) { openVideo(it) }

    /** The videos read so far, keyed by URL, as pages may add some and drop others over time. */
    private val videos = LinkedHashMap<String, PageLink>()
    private var page: PageContent? = null
    private var pageUrl: String? = null
    private var error: String? = null

    /** The card or episode that led to the current page. */
    private var opened: PageLink? = null
    private var playWhenFound = false
    private var askedPageToPlay = false

    /** Whether the page being loaded continues the list of the one before. */
    private var appending = false

    /** Whether a page has been requested but has not started; its first streams may come before it does. */
    private var requested = false

    private val handler = Handler(Looper.getMainLooper())
    private var readsLeft = 0
    private val showingWebPage get() = !content.isVisible

    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    /** Streams seen on the current page, keyed by URL. Main thread only. */
    private val streams = LinkedHashMap<String, DetectedStream>()

    private lateinit var registry: SiteRegistry

    private val pageTools by lazy {
        PageTools(assets.open("page_tools.js").bufferedReader().use { it.readText() })
    }

    /** The known site being browsed, whose rules apply. Read by WebView's background threads. */
    @Volatile
    private var currentSite: Site? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)
        registry = SiteStorage(this).load()
        web = findViewById(R.id.web)
        address = findViewById(R.id.address)
        progress = findViewById(R.id.progress)
        play = findViewById(R.id.play)
        browser = findViewById(R.id.browser)
        fullscreen = findViewById(R.id.fullscreen)

        ViewCompat.setOnApplyWindowInsetsListener(browser) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        setUpWebView()
        address.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) openTypedAddress()
            true
        }
        title = findViewById(R.id.title)
        content = findViewById(R.id.content)
        categories = findViewById(R.id.categories)
        loading = findViewById(R.id.loading)
        empty = findViewById(R.id.empty)
        emptyText = findViewById(R.id.empty_text)
        emptyIcon = findViewById(R.id.empty_icon)
        setUpList()
        findViewById<View>(R.id.back).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        findViewById<View>(R.id.more).setOnClickListener(::showOptions)
        findViewById<View>(R.id.empty_reload).setOnClickListener { web.reload() }
        findViewById<View>(R.id.empty_action).setOnClickListener { showWebPage(true) }
        findViewById<View>(R.id.search).setOnClickListener { showSearchDialog() }
        play.setOnClickListener { chooseStream() }
        onBackPressedDispatcher.addCallback(this) {
            when {
                fullscreen.isVisible -> web.webChromeClient?.onHideCustomView()
                web.canGoBack() -> {
                    opened = null
                    playWhenFound = false
                    appending = false
                    web.goBack()
                }
                else -> finish()
            }
        }

        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) {
            intent.getStringExtra(URL)?.let(::open)
        }
        showWebPage(savedInstanceState?.getBoolean(SHOWING_WEB_PAGE) ?: false)
    }

    private fun setUpList() {
        list = findViewById(R.id.videos)
        list.layoutManager = GridLayoutManager(this, 1).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (position < watchAdapter.itemCount) spanCount else 1
            }
        }
        list.adapter = ConcatAdapter(watchAdapter, videosAdapter)
        layOutCards()
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && isNearEnd()) loadMore()
            }
        })
    }

    /** Sets the columns for the width of the screen and the shape of the pictures. */
    private fun layOutCards() {
        val manager = list.layoutManager as GridLayoutManager
        val width = if (videosAdapter.shape < 1) R.dimen.card_width_poster else R.dimen.card_width_wide
        // Large text needs wider cards, or only a word or two of a title would fit.
        val least = resources.getDimension(width) * resources.configuration.fontScale.coerceIn(1f, 1.5f)
        val screen = resources.configuration.screenWidthDp * resources.displayMetrics.density
        manager.spanCount = (screen / least).toInt().coerceAtLeast(1)
        // Makes all views anew, also for the layout of the video page, which depends on the width.
        val position = manager.onSaveInstanceState()
        list.adapter = list.adapter
        manager.onRestoreInstanceState(position)
    }

    /** Rotation does not restart this screen, as that would load the web page again. */
    override fun onConfigurationChanged(changed: Configuration) {
        super.onConfigurationChanged(changed)
        layOutCards()
    }

    private fun showOptions(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(if (showingWebPage) R.string.show_videos else R.string.show_web_page)
                .setOnMenuItemClickListener { showWebPage(!showingWebPage); true }
            menu.add(R.string.site_menu).setOnMenuItemClickListener { openSiteMenu(); true }
            menu.add(R.string.reload).setOnMenuItemClickListener { web.reload(); true }
            show()
        }
    }

    private fun showWebPage(show: Boolean) {
        content.isVisible = !show
        address.isVisible = show
        // Screen readers would otherwise read the covered page along with the native one.
        web.importantForAccessibility =
            if (show) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        // The page underneath must not be heard while its videos are only being looked up.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) WebViewCompat.setAudioMuted(web, !show)
        updatePlayButton()
        if (!show) startReading()
    }

    @SuppressLint("SetJavaScriptEnabled") // Video sites do not work without it.
    private fun setUpWebView() {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // Scripts may not open pop-up windows on their own.
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            // Lets pages start their player by themselves, which reveals the stream.
            mediaPlaybackRequiresUserGesture = false
        }
        // Embedded players are often hosted on another domain and need their own cookies.
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = BrowserClient()
        web.webChromeClient = BrowserChrome()
    }

    private fun openTypedAddress() {
        val url = WebAddress.normalize(address.text.toString())
        if (url == null) return toast(getString(R.string.invalid_address))
        web.requestFocus()
        WindowInsetsControllerCompat(window, address).hide(WindowInsetsCompat.Type.ime())
        open(url)
    }

    private fun open(url: String, from: PageLink? = null) {
        if (UnsupportedSites.matches(url)) return showUnsupported(url)
        opened = from
        playWhenFound = from != null
        appending = false
        clearPage()
        // Stops reading the old page at once. An address within the same page is not requested.
        requested = pageUrl?.substringBefore('#') != url.substringBefore('#')
        web.loadUrl(url)
    }

    private fun openVideo(link: PageLink) {
        if (link.scripted) return openScripted(link)
        // An episode has no picture of its own, so keep that of its series.
        open(link.url, if (link.image != null) link else link.copy(image = opened?.image))
    }

    /** The page changes by itself after this, with or without loading another one. */
    private fun openScripted(link: PageLink) {
        web.evaluateJavascript(pageTools.openCardScript(link)) { found ->
            if (found != "true") return@evaluateJavascript toast(getString(R.string.no_stream))
            opened = link
            playWhenFound = true
            appending = false
        }
    }

    private fun imageHeaders(): Map<String, String> = buildMap {
        put("User-Agent", web.settings.userAgentString)
        pageUrl?.let { put("Referer", it) }
    }

    // ---- Reading the page ----

    private fun clearPage() {
        streams.clear()
        page = null
        error = null
        askedPageToPlay = false
        if (!appending) videos.clear()
        handler.removeCallbacks(readPage)
        readsLeft = READS
        updateContent()
    }

    /** Pages fill in over time by script, so they are read repeatedly for a while. */
    private fun startReading() {
        readsLeft = READS
        handler.removeCallbacks(readPage)
        handler.post(readPage)
    }

    private val readPage: Runnable = Runnable {
        val url = pageUrl
        if (url == null || showingWebPage) return@Runnable
        web.evaluateJavascript(pageTools.pageScript()) { result ->
            if (url != pageUrl || requested || isDestroyed) return@evaluateJavascript
            pageTools.parsePage(result)?.let(::onPageRead)
            readsLeft--
            updateContent()
            if (readsLeft > 0) handler.postDelayed(readPage, READ_INTERVAL_MS)
        }
        web.evaluateJavascript(pageTools.menuScript(currentSite)) { result ->
            val entries = pageTools.parseMenu(result)
            // Kept from the last page that had one, as the page of a video may not.
            if (entries.isNotEmpty()) categories.showChips(entries, { it.title }, ::chooseCategory)
            if (entries.isNotEmpty()) categories.selectChip(entries.indexOfFirst(::isOpen))
        }
    }

    private fun onPageRead(read: PageContent) {
        page = read
        read.videos.forEach { videos[it.url] = if (it.image != null) it else it.copy(image = videos[it.url]?.image) }
        // Many sites load a picture only once it has been scrolled to.
        if (read.videos.any { it.image == null }) web.evaluateJavascript(pageTools.moreScript(), null)
        if (read.hasPlayer) {
            val headers = mapOf("Referer" to read.url, "User-Agent" to web.settings.userAgentString)
            read.media.filter { it !in streams }
                .mapNotNull { StreamDetector.fromPlayer(it, headers, currentSite) }
                .forEach { streams[it.url] = it }
        }
        if (!read.hasPlayer || !playWhenFound) return
        if (streams.isNotEmpty()) {
            playWhenFound = false
            openPlayer(bestStream())
        } else if (!askedPageToPlay && web.progress == 100) {
            askPageToPlay()
        }
    }

    /** Whether the page is that of the entry or of one below it. Unknown for entries without an address. */
    private fun isOpen(entry: MenuEntry): Boolean =
        entry.url?.let { it.substringBefore('#') == pageUrl?.substringBefore('#') } == true || entry.children.any(::isOpen)

    private fun askPageToPlay() {
        askedPageToPlay = true
        web.evaluateJavascript(pageTools.playScript(), null)
    }

    private fun playOrFind() {
        if (streams.isNotEmpty()) return openPlayer(bestStream())
        playWhenFound = true
        askPageToPlay()
        startReading()
        updateContent()
    }

    /** Adaptive streams come first, as they suit any connection. */
    private fun bestStream(): DetectedStream =
        streams.values.firstOrNull { it.type != StreamType.FILE } ?: streams.values.first()

    private fun updateContent() {
        val link = opened
        val hasPlayer = page?.hasPlayer == true || streams.isNotEmpty()
        val isVideo = !appending && (hasPlayer || (link != null && videos.isEmpty() && readsLeft > 0))
        watchAdapter.state = if (!isVideo) null else WatchState(
            title = page?.title?.takeIf { hasPlayer && it.isNotEmpty() } ?: link?.title.orEmpty(),
            image = link?.image,
            searching = streams.isEmpty() && readsLeft > 0 && (page == null || playWhenFound),
            streamCount = streams.size,
            episodes = page?.episodes.orEmpty(),
            url = pageUrl,
        )
        videosAdapter.submitList(videos.values.filter { it.url != link?.url })
        title.text = currentSite?.nameFor(resources.configuration.locales[0].toLanguageTag())
            ?: pageUrl?.let(WebAddress::displayHostOf)
        val nothing = !isVideo && videos.isEmpty()
        loading.isVisible = nothing && error == null && readsLeft > 0
        empty.isVisible = nothing && !loading.isVisible
        emptyText.text = error?.let { getString(R.string.load_failed, it) } ?: getString(R.string.no_videos)
        emptyIcon.setImageResource(if (error != null) R.drawable.ic_error else R.drawable.ic_movie)
        updatePlayButton()
    }

    private fun isNearEnd(): Boolean {
        val last = (list.layoutManager as GridLayoutManager).findLastVisibleItemPosition()
        return last >= (list.adapter?.itemCount ?: 0) - 6
    }

    private fun loadMore() {
        if (requested) return
        val next = page?.next
        if (next != null) {
            opened = null
            appending = true
            requested = true
            web.evaluateJavascript(pageTools.replaceScript(next), null)
        } else {
            web.evaluateJavascript(pageTools.moreScript(), null)
            startReading()
        }
    }

    private fun chooseCategory(entry: MenuEntry) = openMenuEntry(this, entry, ::follow)

    /** Reads the menu when asked rather than on page load, as many sites build it late by script. */
    private fun openSiteMenu() {
        web.evaluateJavascript(pageTools.menuScript(currentSite)) { result ->
            if (isFinishing) return@evaluateJavascript
            val entries = pageTools.parseMenu(result)
            if (entries.isEmpty()) {
                toast(getString(R.string.no_menu))
            } else {
                showSiteMenu(this, getString(R.string.site_menu), entries, ::follow)
            }
        }
    }

    private fun follow(entry: MenuEntry) {
        val url = entry.url
        if (url != null) open(url) else web.evaluateJavascript(pageTools.clickScript(entry), null)
    }

    private fun showSearchDialog() {
        val content = layoutInflater.inflate(R.layout.dialog_search, null)
        val query = content.findViewById<EditText>(R.id.query)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.search)
            .setView(content)
            .setPositiveButton(R.string.search) { _, _ -> search(query.text.toString().trim()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        query.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                dialog.dismiss()
                search(query.text.toString().trim())
            }
            true
        }
        query.requestFocus()
    }

    private fun search(query: String) {
        if (query.isEmpty()) return
        val site = currentSite
        val url = site?.searchUrlFor(query)
        if (url != null) return open(url)
        web.evaluateJavascript(pageTools.searchScript(query, site)) { found ->
            if (found != "true") toast(getString(R.string.no_search))
        }
    }

    private fun showUnsupported(url: String) =
        toast(getString(R.string.site_not_supported, WebAddress.hostOf(url)))

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun addStream(stream: DetectedStream) {
        streams[stream.url] = stream
        updateContent()
    }

    private fun updatePlayButton() {
        play.text = getString(R.string.play_detected, streams.size)
        play.isVisible = showingWebPage && streams.isNotEmpty()
    }

    private fun chooseStream() {
        val found = streams.values.toList()
        if (found.size == 1) return openPlayer(found.single())
        val labels = found.map { "${it.type.label} · ${it.displayName}" }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choose_stream)
            .setItems(labels.toTypedArray()) { _, index -> openPlayer(found[index]) }
            .show()
    }

    private fun openPlayer(stream: DetectedStream) {
        web.evaluateJavascript("document.querySelectorAll('video,audio').forEach(m => m.pause())", null)
        startActivity(PlayerActivity.intent(this, stream))
    }

    override fun onPause() {
        web.onPause()
        handler.removeCallbacks(readPage)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        if (pageUrl != null) startReading()
    }

    override fun onStop() {
        CookieManager.getInstance().flush()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
        outState.putBoolean(SHOWING_WEB_PAGE, showingWebPage)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        web.destroy()
        super.onDestroy()
    }

    private inner class BrowserClient : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme?.lowercase()
            // Drop intent:, market: and similar links, which ads use to launch other apps.
            if (scheme != "http" && scheme != "https") return true
            if (request.isForMainFrame && UnsupportedSites.matches(request.url.toString())) {
                showUnsupported(request.url.toString())
                return true
            }
            return false
        }

        /** Called on a background thread for every request. Only observes; never alters it. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            if (request.isForMainFrame) {
                currentSite = registry.findByUrl(url)
                // Forget the old page here, as onPageStarted can come after the new one's first streams.
                runOnUiThread { requested = true; clearPage() }
                // Never a stream itself, though it may look like one: Wikimedia's pages end in ".webm".
                return null
            }
            StreamDetector.detect(url, request.requestHeaders, currentSite)
                ?.let { runOnUiThread { addStream(it) } }
            return null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            currentSite = registry.findByUrl(url) // Covers redirects.
            if (!requested) clearPage()
            requested = false
            pageUrl = url
            if (showingWebPage) opened = null
            startReading()
        }

        /** The page crashed or ran out of memory. Without this the whole app would be closed. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            toast(getString(R.string.load_failed, title.text))
            finish()
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
            if (!request.isForMainFrame) return
            error = failure.description.toString()
            updateContent()
        }

        /** Also fires when a single-page site changes the address without loading a page. */
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (!address.hasFocus()) address.setText(url)
            val before = pageUrl
            if (requested || before == null || before == url) return
            pageUrl = url
            // A new path is a new page. Sites also adjust the rest of the address of the same one.
            if (before.substringBefore('#').substringBefore('?') != url.substringBefore('#').substringBefore('?')) {
                clearPage()
                startReading()
            }
        }
    }

    private inner class BrowserChrome : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progress.progress = newProgress
            progress.visibility = if (newProgress < 100) View.VISIBLE else View.INVISIBLE
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (fullscreen.isVisible) return callback.onCustomViewHidden()
            fullscreenCallback = callback
            fullscreen.addView(view)
            fullscreen.isVisible = true
            browser.isVisible = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            window.hideSystemBars()
        }

        override fun onHideCustomView() {
            if (!fullscreen.isVisible) return
            fullscreen.removeAllViews()
            fullscreen.isVisible = false
            browser.isVisible = true
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            window.showSystemBars()
            fullscreenCallback?.onCustomViewHidden()
            fullscreenCallback = null
        }
    }

    companion object {
        private const val URL = "url"
        private const val SHOWING_WEB_PAGE = "showing_web_page"
        private const val READS = 30
        private const val READ_INTERVAL_MS = 1000L

        fun intent(context: Context, url: String): Intent =
            Intent(context, BrowserActivity::class.java).putExtra(URL, url)
    }
}
