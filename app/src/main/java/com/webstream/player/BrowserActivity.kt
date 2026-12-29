package com.webstream.player

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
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
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.webstream.shared.DetectedStream
import com.webstream.shared.MenuEntry
import com.webstream.shared.PageContent
import com.webstream.shared.PageLink
import com.webstream.shared.PageTools
import com.webstream.shared.StreamDetector
import com.webstream.shared.StreamQueue
import com.webstream.shared.UnsupportedSites
import com.webstream.shared.WebAddress

/**
 * Shows a website's videos, menus and search natively, and plays its streams in [PlayerActivity].
 * Everything on screen is native. [PageParser] reads the website's pages out of sight.
 */
class BrowserActivity : AppCompatActivity(), PageParser.Listener {

    private lateinit var parser: PageParser
    private lateinit var progress: ProgressBar
    private lateinit var title: TextView
    private lateinit var categories: ChipGroup
    private lateinit var loading: View
    private lateinit var empty: View
    private lateinit var emptyText: TextView
    private lateinit var emptyIcon: ImageView
    private lateinit var list: RecyclerView

    private val videosAdapter = VideosAdapter(::imageHeaders, { list.post(::layOutCards) }) { openVideo(it) }
    private val watchAdapter = WatchAdapter(::imageHeaders, ::playOrFind, ::chooseStream) { openVideo(it) }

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

    /** When the current page was asked for, when it last changed, and how large it was then. */
    private var askedAt = 0L
    private var changedAt = 0L
    private var pageSize = 0

    /** When the page was last scrolled on to load its pictures. */
    private var scrolledAt = 0L

    /** What the page showed before it changed its address by script, which it may show a moment longer. */
    private var leftTitles: Set<String> = emptySet()

    /** The page that the categories shown are from, and one to choose once that page is back. */
    private var menuUrl: String? = null
    private var wanted: MenuEntry? = null

    /** Streams seen on the current page, keyed by URL. Main thread only. */
    private val streams = LinkedHashMap<String, DetectedStream>()

    private val pageTools by lazy {
        PageTools(assets.open("page_tools.js").bufferedReader().use { it.readText() })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)
        progress = findViewById(R.id.progress)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.browser)) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        parser = PageParser(this, SiteStorage(this).load(), this)
        title = findViewById(R.id.title)
        categories = findViewById(R.id.categories)
        loading = findViewById(R.id.loading)
        empty = findViewById(R.id.empty)
        emptyText = findViewById(R.id.empty_text)
        emptyIcon = findViewById(R.id.empty_icon)
        setUpList()
        findViewById<View>(R.id.back).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        findViewById<View>(R.id.more).setOnClickListener(::showOptions)
        findViewById<View>(R.id.empty_reload).setOnClickListener { parser.reload() }
        findViewById<View>(R.id.search).setOnClickListener { showSearchDialog() }
        onBackPressedDispatcher.addCallback(this) {
            if (!parser.canGoBack) return@addCallback finish()
            opened = null
            playWhenFound = false
            appending = false
            wanted = null
            parser.goBack()
        }

        if (savedInstanceState == null || !parser.restore(savedInstanceState, intent.getStringExtra(URL).orEmpty())) {
            intent.getStringExtra(URL)?.let(::open)
        }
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

    /** Rotation does not restart this screen, as that would read the page again. */
    override fun onConfigurationChanged(changed: Configuration) {
        super.onConfigurationChanged(changed)
        layOutCards()
    }

    private fun showOptions(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(R.string.site_menu).setOnMenuItemClickListener { openSiteMenu(); true }
            menu.add(R.string.reload).setOnMenuItemClickListener { parser.reload(); true }
            show()
        }
    }

    private fun open(url: String, from: PageLink? = null) {
        if (UnsupportedSites.matches(url)) return onUnsupported(url)
        opened = from
        playWhenFound = from != null
        wanted = null
        appending = false
        clearPage()
        // Stops reading the old page at once. An address within the same page is not requested.
        requested = pageUrl?.substringBefore('#') != url.substringBefore('#')
        parser.load(url)
    }

    private fun openVideo(link: PageLink) {
        if (link.scripted) return openScripted(link)
        // An episode has no picture of its own, so keep that of its series.
        open(link.url, if (link.image != null) link else link.copy(image = opened?.image))
    }

    /** The page changes by itself after this, with or without loading another one. */
    private fun openScripted(link: PageLink) {
        parser.runTap(pageTools.openCardScript(link)) { found ->
            if (found != "true") return@runTap toast(getString(R.string.no_stream))
            opened = link
            playWhenFound = true
            appending = false
        }
    }

    private fun imageHeaders(): Map<String, String> = buildMap {
        put("User-Agent", parser.userAgent)
        pageUrl?.let { put("Referer", it) }
    }

    // ---- Reading the page ----

    private fun clearPage() {
        streams.clear()
        page = null
        error = null
        askedPageToPlay = false
        if (!appending) videos.clear()
        askedAt = SystemClock.uptimeMillis()
        changedAt = askedAt
        pageSize = 0
        leftTitles = emptySet()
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
        if (url == null) return@Runnable
        parser.run(pageTools.pageScript()) { result ->
            if (url != pageUrl || requested || isDestroyed) return@run
            pageTools.parsePage(result)?.let(::onPageRead)
            readsLeft--
            updateContent()
            if (readsLeft > 0) handler.postDelayed(readPage, if (readsLeft > SLOW_READS) FAST_READ_MS else SLOW_READ_MS)
        }
        parser.run(pageTools.menuScript(parser.site)) { result ->
            val entries = pageTools.parseMenu(result)
            // Kept from the last page that had one, as the page of a video may not.
            if (entries.isEmpty() || url != pageUrl || requested) return@run
            menuUrl = url
            categories.showChips(entries, { it.title }, ::chooseCategory)
            categories.selectChip(entries.indexOfFirst(::isOpen))
            val again = wanted ?: return@run
            entries.flatMap { listOf(it) + it.children }.firstOrNull { it.title == again.title }?.let {
                wanted = null
                follow(it)
            }
        }
    }

    private fun onPageRead(latest: PageContent) {
        // A page may put its player away once that is refused the stream.
        val read = latest.copy(hasPlayer = latest.hasPlayer || page?.hasPlayer == true)
        val now = SystemClock.uptimeMillis()
        // Mostly the videos of the page before means that this one is still to replace them.
        if (now - askedAt < LEFT_PAGE_MS && read.videos.count { it.title in leftTitles } * 2 > read.videos.size) return
        if (read.size != pageSize) {
            pageSize = read.size
            changedAt = now
        }
        page = read
        read.videos.forEach { videos[it.url] = if (it.image != null) it else it.copy(image = videos[it.url]?.image) }
        // Many sites load a picture only once it has been scrolled to.
        if (read.videos.any { it.image == null } && now - scrolledAt >= SCROLL_MS) {
            scrolledAt = now
            parser.run(pageTools.moreScript())
        }
        if (read.hasPlayer) {
            val headers = mapOf("Referer" to read.url, "User-Agent" to parser.userAgent)
            read.media.filter { it !in streams && !parser.isBlocked(it) }
                .mapNotNull { StreamDetector.fromPlayer(it, headers, parser.site) }
                .forEach { streams[it.url] = it }
        }
        if (!read.hasPlayer || !playWhenFound) return
        if (streams.isNotEmpty()) {
            playWhenFound = false
            openPlayer()
        } else if (!askedPageToPlay && parser.isLoaded) {
            askPageToPlay()
        }
    }

    /** Whether the page is that of the entry or of one below it. Unknown for entries without an address. */
    private fun isOpen(entry: MenuEntry): Boolean =
        entry.url?.let { it.substringBefore('#') == pageUrl?.substringBefore('#') } == true || entry.children.any(::isOpen)

    private fun askPageToPlay() {
        askedPageToPlay = true
        parser.run(pageTools.playScript())
    }

    private fun playOrFind() {
        if (streams.isNotEmpty()) return openPlayer()
        playWhenFound = true
        askPageToPlay()
        startReading()
        updateContent()
    }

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
        title.text = parser.site?.nameFor(resources.configuration.locales[0].toLanguageTag())
            ?: pageUrl?.let(WebAddress::displayHostOf)
        val nothing = !isVideo && videos.isEmpty()
        loading.isVisible = nothing && error == null && readsLeft > 0 && !isSettled()
        empty.isVisible = nothing && !loading.isVisible
        emptyText.text = error?.let { getString(R.string.load_failed, it) } ?: getString(R.string.no_videos)
        emptyIcon.setImageResource(if (error != null) R.drawable.ic_error else R.drawable.ic_movie)
    }

    /** Whether the page has loaded and stopped changing. It is still read for a while, in case it goes on. */
    private fun isSettled(): Boolean =
        page != null && parser.isLoaded && SystemClock.uptimeMillis() - changedAt >= SETTLED_MS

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
            parser.run(pageTools.replaceScript(next))
        } else {
            parser.run(pageTools.moreScript())
            startReading()
        }
    }

    private fun chooseCategory(entry: MenuEntry) = openMenuEntry(this, entry, ::follow)

    /** Reads the menu when asked rather than on page load, as many sites build it late by script. */
    private fun openSiteMenu() {
        parser.run(pageTools.menuScript(parser.site)) { result ->
            if (isFinishing) return@run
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
        if (url != null) return open(url)
        parser.runTap(pageTools.clickScript(entry)) { found ->
            // The page may have changed to one without this menu. Then go back to where it was.
            val menuPage = menuUrl
            if (found == "true" || menuPage == null || isDestroyed) return@runTap
            open(menuPage)
            wanted = entry
        }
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
        val site = parser.site
        val url = site?.searchUrlFor(query)
        if (url != null) return open(url)
        parser.runTap(pageTools.searchScript(query, site)) { found ->
            if (found != "true") toast(getString(R.string.no_search))
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun chooseStream() {
        val found = streams.values.toList()
        if (found.size == 1) return openPlayer(found.single())
        val labels = found.map { "${it.type.label} · ${it.displayName}" }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choose_stream)
            .setItems(labels.toTypedArray()) { _, index -> openPlayer(found[index]) }
            .show()
    }

    /** The other streams are passed along too, in case [chosen] or the best one does not play. */
    private fun openPlayer(chosen: DetectedStream? = null) {
        parser.run("document.querySelectorAll('video,audio').forEach(m => m.pause())")
        val title = page?.title?.ifEmpty { null } ?: opened?.title.orEmpty()
        val order = StreamQueue.playbackOrder(streams.values, chosen)
        startActivity(PlayerActivity.intent(this, title, order, parser::cookiesFor))
    }

    override fun onPause() {
        parser.pause()
        handler.removeCallbacks(readPage)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        parser.resume()
        if (pageUrl != null) startReading()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        parser.save(outState)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        parser.close()
        super.onDestroy()
    }

    // ---- From the parser ----

    override fun onPageRequested() {
        requested = true
        clearPage()
    }

    override fun onPageStarted(url: String) {
        if (!requested) clearPage()
        requested = false
        pageUrl = url
        startReading()
    }

    override fun onAddressChanged(url: String) {
        val before = pageUrl
        if (requested || before == null || before == url) return
        pageUrl = url
        val titles = videos.values.mapTo(HashSet()) { it.title }
        // A new path is a new page. Sites also adjust the rest of the address of the same one.
        if (before.substringBefore('#').substringBefore('?') != url.substringBefore('#').substringBefore('?')) {
            clearPage()
            leftTitles = titles
            startReading()
        }
    }

    override fun onStreamFound(stream: DetectedStream) {
        streams[stream.url] = stream
        updateContent()
    }

    override fun onProgress(percent: Int) {
        progress.progress = percent
        progress.visibility = if (percent < 100) View.VISIBLE else View.INVISIBLE
    }

    override fun onFailed(reason: String) {
        error = reason
        updateContent()
    }

    override fun onStayed() {
        if (!requested) return
        requested = false
        opened = null
        playWhenFound = false
        appending = false
        if (pageUrl != null) startReading() else readsLeft = 0
        updateContent()
    }

    override fun onUnsupported(url: String) =
        toast(getString(R.string.site_not_supported, WebAddress.hostOf(url)))

    override fun onCrashed() {
        toast(getString(R.string.load_failed, title.text))
        finish()
    }

    companion object {
        private const val URL = "url"

        /** A new page is read often at first, as that is when its list appears, and then less so. */
        private const val READS = 42
        private const val SLOW_READS = 26
        private const val FAST_READ_MS = 250L
        private const val SLOW_READ_MS = 1000L
        private const val SETTLED_MS = 3000L
        private const val SCROLL_MS = 700L
        private const val LEFT_PAGE_MS = 1500L

        fun intent(context: Context, url: String): Intent =
            Intent(context, BrowserActivity::class.java).putExtra(URL, url)
    }
}
