package com.webstream.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.webstream.shared.DetectedStream
import com.webstream.shared.ListPage
import com.webstream.shared.MenuEntry
import com.webstream.shared.PageContent
import com.webstream.shared.PageLink
import com.webstream.shared.PageTools
import com.webstream.shared.SiteMenu
import com.webstream.shared.StreamDetector
import com.webstream.shared.StreamQueue
import com.webstream.shared.UnsupportedSites
import com.webstream.shared.WatchHistory
import com.webstream.shared.WebAddress
import com.webstream.shared.episodeTitle

/**
 * Shows a website's videos, menus and search natively, and plays its streams in [PlayerActivity].
 * Everything on screen is native. [PageParser] reads the website's pages out of sight.
 */
class BrowserActivity : AppCompatActivity(), PageParser.Listener {

    private lateinit var parser: PageParser
    private lateinit var progress: ProgressBar
    private lateinit var title: TextView
    private lateinit var address: TextView
    private lateinit var menuRow: LinearLayout
    private lateinit var loading: View
    private lateinit var empty: View
    private lateinit var emptyText: TextView
    private lateinit var emptyIcon: ImageView
    private lateinit var list: RecyclerView

    private val videosAdapter = VideosAdapter(::imageHeaders, { list.post(::layOutCards) }) { openVideo(it) }
    private val watchAdapter = WatchAdapter(::imageHeaders, ::playOrFind, ::chooseStream) { openVideo(it) }

    private val pagesAdapter = PagesAdapter(::openListPage)

    /** The videos read so far, keyed by URL, as pages may add some and drop others over time. */
    private val videos = LinkedHashMap<String, PageLink>()
    private var page: PageContent? = null
    private var pageUrl: String? = null
    private var error: String? = null

    /** The card or episode that led to the current page. */
    private var opened: PageLink? = null
    private var playWhenFound = false

    /** The video whose page, or whose episode's page, is open, and the same for the pages before. */
    private var video: PageLink? = null
    private val videoOfPage = HashMap<String, PageLink>()
    private lateinit var watchLog: WatchLog
    private var watched = WatchHistory()
    private var askedPageToPlay = false

    /** Whether the app itself went on from the video's page to the one with its player. It does so only once. */
    private var hasGoneOn = false

    /** The episode after the one in the player, and whether it is being found while the player is in front. */
    private var nextEpisode: PageLink? = null
    private var goingOn = false
    private val goOn: () -> Boolean = ::openNextEpisode

    /** Whether the page being loaded continues the list of the one before. */
    private var appending = false

    /** The first page of the list being continued. */
    private var listStart: String? = null

    /** Whether a page has been requested but has not started; its first streams may come before it does. */
    private var requested = false

    /** The address that the app asked for last. */
    private var asked: String? = null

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

    /** Whether videos of the page before may be shown, as nothing else had come for a while. */
    private var mayShowLeft = false

    /**
     * The size of the page when something in it was clicked, until it changes. Some sites then show another
     * video in place, at the same address.
     */
    private var clickedSize: Int? = null

    /** Whether the page has done so, and its address says nothing about the video. */
    private var changedInPlace = false

    /** Whether to show the list from its top, once it has something. */
    private var toTop = false

    /** The categories shown, and the titles that lead to the chosen one. */
    private var menu = SiteMenu(emptyList())
    private var chosen: List<String> = emptyList()

    /** Whether [menu] is the site's whole one, from [SiteMenuReader], rather than that of the page shown. */
    private var isWholeMenu = false
    private var askedForWholeMenu = false

    /** Whether the address of a chosen category is being looked up. */
    private var resolving = false

    /** The page last seen with a menu, its entries, and one to click once that page is back. */
    private var menuUrl: String? = null
    private var pageMenu: List<MenuEntry> = emptyList()

    /** The menu of the first page, which tells whether the site's page for phones gives a whole one. */
    private var firstMenu: SiteMenu? = null
    private var wanted: List<String>? = null

    /** The category whose page was asked for, and the one that was clicked and whose address is to come. */
    private var entered: List<String>? = null
    private var clicked: List<String>? = null

    /** Streams seen on the current page, keyed by URL. Main thread only. */
    private val streams = LinkedHashMap<String, DetectedStream>()

    /**
     * The addresses of those of the video before, and since when. Until its page has gone or changed, that may
     * ask for them again, often with another token. They must not be taken for those of the next video.
     */
    private var leftStreams: Set<String> = emptySet()
    private var leftAt = 0L

    /** Whether another page has been loaded since then, rather than the same one changing. */
    private var hasLoaded = false

    /** Found since, but much like [leftStreams]. Only used if nothing else comes. */
    private val doubtful = LinkedHashMap<String, DetectedStream>()

    private val pageTools by lazy {
        PageTools(assets.open("page_tools.js").bufferedReader().use { it.readText() })
    }

    private lateinit var start: String
    private lateinit var pageLog: PageLog
    private lateinit var menus: MenuStorage
    private val lazyMenuReader = lazy { SiteMenuReader(this, SiteStorage(this).load(), pageTools, start) }
    private val menuReader by lazyMenuReader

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
        start = intent.getStringExtra(URL).orEmpty()
        pageLog = PageLog(this)
        menus = MenuStorage(this)
        watchLog = WatchLog(this)
        title = findViewById(R.id.title)
        address = findViewById(R.id.address)
        menuRow = findViewById(R.id.menu_row)
        loading = findViewById(R.id.loading)
        empty = findViewById(R.id.empty)
        emptyText = findViewById(R.id.empty_text)
        emptyIcon = findViewById(R.id.empty_icon)
        setUpList()
        menus.load(start)?.withoutSharedAddresses()?.let {
            menu = it
            isWholeMenu = true
            askedForWholeMenu = System.currentTimeMillis() - it.readAt < MENU_KEPT_MS
            showMenu()
        }
        findViewById<View>(R.id.address_area).apply {
            setOnClickListener { copyAddress() }
            ViewCompat.replaceAccessibilityAction(
                this, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, getString(R.string.copy_address), null
            )
        }
        findViewById<View>(R.id.back).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        findViewById<View>(R.id.more).setOnClickListener(::showOptions)
        findViewById<View>(R.id.empty_reload).setOnClickListener { refresh() }
        findViewById<View>(R.id.refresh).setOnClickListener { refresh() }
        findViewById<View>(R.id.search).setOnClickListener { showSearchDialog() }
        onBackPressedDispatcher.addCallback(this) {
            if (resolving) return@addCallback stopResolving()
            if (!parser.canGoBack) return@addCallback finish()
            leftStreams = emptySet()
            opened = null
            video = null
            chosen = emptyList()
            entered = null
            clicked = null
            playWhenFound = false
            appending = false
            wanted = null
            parser.goBack()
        }

        if (savedInstanceState == null || !parser.restore(savedInstanceState, start)) open(start)
    }

    private fun setUpList() {
        list = findViewById(R.id.videos)
        list.layoutManager = GridLayoutManager(this, 1).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = 
                    if (position < watchAdapter.itemCount || position >= watchAdapter.itemCount + videosAdapter.itemCount) spanCount else 1
            }
        }
        list.adapter = ConcatAdapter(watchAdapter, videosAdapter, pagesAdapter)
        list.itemAnimator = null // Lists come in parts, and fading each in would leave the screen blank at first.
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
            menu.add(R.string.copy_address).setOnMenuItemClickListener { copyAddress(); true }
            menu.add(R.string.page_addresses).setOnMenuItemClickListener { showAddresses(); true }
            if (watched.keys.isNotEmpty()) {
                menu.add(R.string.clear_watched).setOnMenuItemClickListener { askToClearWatched(); true }
            }
            menu.add(R.string.reload).setOnMenuItemClickListener { refresh(); true }
            show()
        }
    }

    /** Loads the page again, at once clearing what is shown, so that it can be seen to work. */
    private fun refresh() {
        // What was chosen may not have come yet. The page itself is still the one before then.
        if (resolving) return choose(chosen)
        val first = listStart.takeIf { appending }
        val awaited = asked.takeIf { requested || pageUrl == null }
        val unanswered = clicked
        // The address leads to what the page showed first, not to what it has put in its place since.
        if (changedInPlace) {
            opened = null
            video = null
        }
        appending = false
        clicked = null
        clearPage()
        requested = true
        // In place of the last page of the list, as that is not one to go back to.
        if (first != null && pageUrl != null) {
            asked = first
            return parser.refresh(pageTools.replaceScript(first))
        }
        if (awaited != null && awaited != pageUrl) return parser.load(awaited, anew = true)
        asked = pageUrl
        wanted = unanswered ?: wanted
        parser.refresh()
    }

    private fun open(url: String, from: PageLink? = null) {
        if (UnsupportedSites.matches(url)) return onUnsupported(url)
        opened = from
        if (from == null) video = null
        playWhenFound = from != null
        wanted = null
        entered = null
        clicked = null
        appending = false
        val titles = titlesToLeave()
        clearPage()
        asked = url
        // Stops reading the old page at once. An address within the same page is not requested.
        requested = pageUrl?.substringBefore('#') != url.substringBefore('#')
        if (from == null) leftStreams = emptySet()
        if (!requested && pageUrl != url) leftTitles = titles
        parser.load(url)
    }

    private fun openVideo(link: PageLink, isEpisode: Boolean = link in page?.episodes.orEmpty()) {
        val before = video
        hasGoneOn = false
        leftStreams = if (isEpisode && link == playingEpisode()) emptySet() else streams.keys.toSet()
        leftAt = SystemClock.uptimeMillis()
        hasLoaded = false
        if (!isEpisode) video = link
        if (link.scripted) return openScripted(link, isEpisode, before)
        // An episode has no picture of its own, so keep that of its series.
        open(link.url, if (link.image != null) link else link.copy(image = opened?.image))
    }

    /** Goes on from the page of a video to the one that plays it, which is still the same video. */
    private fun openPlayerPage(play: PageLink) {
        val film = video
        val title = opened?.title ?: page?.title.orEmpty()
        openVideo(play.copy(title = title, image = opened?.image))
        if (film != null) video = film
    }

    /** The page changes by itself after this, with or without loading another one. */
    private fun openScripted(link: PageLink, isEpisode: Boolean, videoBefore: PageLink?) {
        // The page may go to another episode while keeping its address, but not its stream.
        if (isEpisode) {
            streams.clear()
            doubtful.clear()
            askedPageToPlay = false
        }
        val before = opened
        opened = if (isEpisode) link.copy(image = opened?.image) else link
        playWhenFound = true
        appending = false
        // At once, so that the tap is seen to work. The site may take a while.
        if (!isEpisode) awaitChange()
        parser.runTap(pageTools.openCardScript(link)) { found ->
            if (isDestroyed) return@runTap
            if (found == "true") return@runTap startReading()
            video = videoBefore
            opened = before
            playWhenFound = false
            clickedSize = null
            leftTitles = emptySet()
            startReading()
            toast(getString(R.string.not_opened))
        }
    }

    /**
     * The videos that the page shows now, to tell them from those to come. They are off the screen already if
     * a click is what changes the page.
     */
    private fun titlesToLeave(): Set<String> =
        if (videos.isEmpty()) leftTitles else videos.values.mapTo(HashSet()) { it.title }

    /** Clears the screen for what a click in the page is about to bring, whether or not its address changes. */
    private fun awaitChange() {
        val titles = titlesToLeave()
        val size = pageSize
        clearPage()
        leftTitles = titles
        clickedSize = size
    }

    private fun imageHeaders(): Map<String, String> = buildMap {
        put("User-Agent", parser.userAgent)
        pageUrl?.let { put("Referer", it) }
    }

    // ---- Reading the page ----

    private fun clearPage() {
        streams.clear()
        doubtful.clear()
        page = null
        error = null
        askedPageToPlay = false
        if (!appending) {
            videos.clear()
            toTop = true
        }
        askedAt = SystemClock.uptimeMillis()
        changedAt = askedAt
        pageSize = 0
        leftTitles = emptySet()
        mayShowLeft = false
        clickedSize = null
        changedInPlace = false
        handler.removeCallbacks(readPage)
        readsLeft = READS
        updateContent()
    }

    /** Pages fill in over time by script, so they are read repeatedly for a while. */
    private fun startReading() {
        readsLeft = READS
        parser.wake()
        handler.removeCallbacks(readPage)
        handler.post(readPage)
    }

    private val readPage: Runnable = Runnable {
        val url = pageUrl
        if (url == null) return@Runnable
        // In case that this reading gets no answer, or one for a page that has gone since.
        handler.postDelayed(readPage, NO_ANSWER_MS)
        parser.run(pageTools.pageScript()) { result ->
            if (url != pageUrl || requested || isDestroyed) return@run
            pageTools.parsePage(result)?.let(::onPageRead)
            readsLeft--
            updateContent()
            readWholeMenuOnce()
            // The address may only work within the site itself.
            val path = entered
            if (path != null && videos.isEmpty() && page?.hasPlayer == false && isSettled()) {
                entered = null
                enterFromPage(path)
            }
            if (wanted != null && isSettled()) {
                wanted = null
                toast(getString(R.string.not_opened))
            }
            // Where all fits on the screen, there is no scrolling to ask for more.
            if (page?.next != null && isSettled() && videos.isNotEmpty() && !list.canScrollVertically(1)) loadMore()
            if (canRest()) parser.rest() else parser.wake()
            handler.removeCallbacks(readPage)
            if (readsLeft > 0) handler.postDelayed(readPage, if (readsLeft > SLOW_READS) FAST_READ_MS else SLOW_READ_MS)
        }
        parser.run(pageTools.menuScript(parser.site)) { result ->
            val entries = pageTools.parseMenu(result)
            // Kept from the last page that had one, as the page of a video may not.
            if (entries.isEmpty() || url != pageUrl || requested) return@run
            menuUrl = url
            pageMenu = entries
            firstMenu = firstMenu ?: SiteMenu(entries)
            if (!isWholeMenu) {
                menu = SiteMenu(entries)
                showMenu()
            }
            val again = wanted ?: return@run
            entryOfPage(again)?.let {
                wanted = null
                clickEntry(again, it)
            }
        }
    }

    /** Whether the page has nothing more to do, as far as can be told. It is still read for a while. */
    private fun canRest(): Boolean {
        val read = page ?: return false
        if (read.hasPlayer && streams.isEmpty()) return false
        return readsLeft <= 0 || (isSettled() && videos.values.none { it.image == null })
    }

    private fun onPageRead(latest: PageContent) {
        // A page may put its player away once that is refused the stream.
        val read = latest.copy(hasPlayer = latest.hasPlayer || page?.hasPlayer == true)
        val now = SystemClock.uptimeMillis()
        // Mostly the videos of the page before means that this one is still to replace them.
        val isLeft = read.videos.count { it.title in leftTitles } * 2 > read.videos.size
        val sizeBefore = clickedSize
        if (sizeBefore != null) {
            if (isLeft && read.size == sizeBefore) {
                if (now - askedAt < NO_CHANGE_MS) return
                opened = null
                video = null
                clicked = null
                playWhenFound = false
                toast(getString(R.string.not_opened))
            } else {
                changedInPlace = true
            }
            clickedSize = null
            mayShowLeft = isLeft
        } else if (isLeft) {
            if (now - askedAt < LEFT_PAGE_MS) return
            mayShowLeft = true
        } else if (mayShowLeft) {
            mayShowLeft = false
            videos.clear()
            toTop = true
        }
        if (read.size != pageSize) {
            pageSize = read.size
            changedAt = now
        }
        page = read
        // A category is better known by its name in the menu, as many sites title all pages alike.
        if (read.url == pageUrl) pageLog.add(read.url, menu.pathOf(read.url)?.joinToString(" › ") ?: read.title)
        read.videos.forEach { videos[it.url] = if (it.image != null) it else it.copy(image = videos[it.url]?.image) }
        // Many sites load a picture only once it has been scrolled to.
        if (read.videos.any { it.image == null } && now - scrolledAt >= SCROLL_MS) {
            scrolledAt = now
            parser.run(pageTools.moreScript())
        }
        if (read.hasPlayer) {
            val headers = mapOf("Referer" to read.url, "User-Agent" to parser.userAgent)
            read.media.filter { it !in streams && !isLeftStream(it, read.url) && !parser.isBlocked(it) }
                .mapNotNull { StreamDetector.fromPlayer(it, headers, parser.site) }
                .forEach { streams[it.url] = it }
        }
        if (streams.isEmpty()) streams.putAll(doubtful.filterKeys { !isLeftStream(it) })
        val play = read.play
        if (playWhenFound && play != null && !hasGoneOn && !read.hasPlayer && !read.isSeries && streams.isEmpty() &&
            !TRAILER.containsMatchIn(play.title) && parser.isLoaded && now - changedAt >= GO_ON_MS
        ) {
            // A single video leaves nothing to choose on its page.
            openPlayerPage(play)
            hasGoneOn = true
            return
        }
        if (!read.hasPlayer || !playWhenFound) return
        if (streams.isNotEmpty()) {
            // The next episode may be among those still to come.
            if (read.gathering) return
            playWhenFound = false
            openPlayer()
        } else if (!askedPageToPlay && parser.isLoaded) {
            askPageToPlay()
        }
    }

    private fun askPageToPlay() {
        askedPageToPlay = true
        parser.run(pageTools.playScript())
    }

    private fun playOrFind() {
        if (streams.isNotEmpty()) return openPlayer()
        page?.takeIf { it.isSeries && !it.hasPlayer }?.let { series ->
            return openVideo(series.episodes.firstOrNull { it.title == series.episode } ?: series.episodes.first())
        }
        page?.play?.let { return openPlayerPage(it) }
        playWhenFound = true
        askPageToPlay()
        startReading()
        updateContent()
    }

    private fun updateContent() {
        val link = opened
        val hasPlayer = page?.hasPlayer == true || streams.isNotEmpty()
        // Many sites show a series on a page of its own, and play it on that of an episode.
        val isSeries = !hasPlayer && page?.isSeries == true
        val leadsToPlayer = !hasPlayer && !isSeries && page?.play != null
        // What was opened stays at the top, even if it cannot be played. Else its page would seem to be only the
        // other videos on it.
        val isVideo = !appending && (hasPlayer || isSeries || leadsToPlayer || (link != null && (videos.isNotEmpty() || readsLeft > 0)))
        val hasNone = !hasPlayer && !isSeries && !leadsToPlayer && isSettled()
        val wasAtTop = !list.canScrollVertically(-1)
        val stateBefore = watchAdapter.state
        watchAdapter.state = if (!isVideo) null else WatchState(
            title = when {
                isSeries -> page?.title?.ifEmpty { null } ?: link?.title.orEmpty()
                hasPlayer || page == null -> playingTitle()
                else -> link?.title ?: page?.title.orEmpty()
            },
            image = link?.image,
            tried = (askedPageToPlay && !isSeries) || hasNone,
            canPlay = !hasNone,
            searching = !hasNone && !leadsToPlayer && !isSeries && streams.isEmpty() && readsLeft > 0 && (page == null || playWhenFound),
            streamCount = streams.size,
            episodes = page?.episodes.orEmpty(),
            url = pageUrl,
            episode = (if (hasPlayer) playingEpisode()?.title else null) ?: page?.episode,
            watchedEpisodes = page?.episodes.orEmpty().filterTo(HashSet()) { episodeKeys(it).any(watched.keys::contains) },
        )
        // Else the list would keep its place, below what was put above it.
        val cards = videos.values.filter { it.url != link?.url }
        val hasChanged = cards != videosAdapter.currentList || watchAdapter.state != stateBefore
        val showTop = toTop || (wasAtTop && hasChanged)
        if (videos.isNotEmpty()) toTop = false
        pagesAdapter.pages = if (cards.isEmpty()) emptyList() else page?.pages.orEmpty()
        videosAdapter.submitList(cards) {
            if (showTop && list.scrollState == RecyclerView.SCROLL_STATE_IDLE) list.scrollToPosition(0)
        }
        title.text = parser.site?.nameFor(resources.configuration.locales[0].toLanguageTag())
            ?: pageUrl?.let(WebAddress::displayHostOf)
        address.text = pageUrl?.let(Uri::decode)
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
        // Those pages are for the user to choose. The website shows one in place of another.
        if (requested || page?.pages.orEmpty().isNotEmpty()) return
        val next = page?.next
        if (next != null) {
            opened = null
            if (!appending) listStart = pageUrl
            appending = true
            requested = true
            parser.run(pageTools.replaceScript(next))
        } else {
            parser.run(pageTools.moreScript())
            startReading()
        }
    }

    private fun openListPage(target: ListPage) {
        if (target.current) return
        opened = null
        video = null
        playWhenFound = false
        appending = false
        awaitChange()
        // From its top, as pictures may only load once scrolled to.
        parser.runTap("(function () { var found = ${pageTools.openCardScript(target.url)}; scrollTo(0, 0); return found; })()") { found ->
            if (isDestroyed) return@runTap
            startReading()
            if (found == "true") return@runTap
            clickedSize = null
            leftTitles = emptySet()
            toast(getString(R.string.not_opened))
        }
    }

    // ---- Watch history ----

    private fun host() = pageUrl?.let(WebAddress::hostOf).orEmpty()

    private fun episodeKeys(episode: PageLink) =
        WatchHistory.episodeKeys(host(), video?.title ?: page?.title.orEmpty(), episode)

    /** The episode that the page plays, if it tells or if it was chosen here. It may be missing from the page's list. */
    private fun playingEpisode(): PageLink? {
        val episodes = page?.episodes.orEmpty()
        // The one chosen comes first, as the page's own mark may lag behind. A video could have a number for a title.
        val chosen = opened?.takeIf { it.title != video?.title }
        return episodes.firstOrNull { it.url == chosen?.url }
            ?: episodes.firstOrNull { it.title == chosen?.title }
            ?: episodes.firstOrNull { it.url == pageUrl }
            ?: episodes.firstOrNull { it.title == page?.episode }
            ?: chosen
    }

    /** Not simply the page's title, which may still be that of the episode before, or never tell the episode. */
    private fun playingTitle(): String {
        val ofPage = page?.title.orEmpty()
        return playingEpisode()?.let { episodeTitle(video?.title ?: ofPage, it) } ?: ofPage.ifEmpty { opened?.title.orEmpty() }
    }

    /** What plays on this page: the page itself, the video it belongs to, and the episode that is open. */
    private fun playingKeys(): List<String> {
        val episode = playingEpisode()?.takeIf { it in page?.episodes.orEmpty() }
        return listOfNotNull(
            pageUrl?.takeIf { !changedInPlace }?.let(WatchHistory::pageKey),
            video?.let { WatchHistory.videoKey(host(), it) },
        ) + episode?.let(::episodeKeys).orEmpty()
    }

    private fun showWatched() {
        val latest = watchLog.history
        if (latest == watched) return
        watched = latest
        videosAdapter.isWatched = { WatchHistory.videoKey(host(), it) in latest.keys }
        updateContent()
    }

    private fun askToClearWatched() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clear_watched)
            .setMessage(R.string.clear_watched_question)
            .setPositiveButton(R.string.clear) { _, _ ->
                watchLog.clear()
                showWatched()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- Menu ----

    /** Shows the headings of the menu, with the entries of the chosen one in a second row. */
    private fun showMenu() {
        // What each level is below: nothing, the chosen category, the chosen entry of that, and so on.
        val above = (0..chosen.size).map(chosen::take).filter { entriesBelow(it).isNotEmpty() }
        while (menuRow.childCount > above.size) menuRow.removeViewAt(menuRow.childCount - 1)
        while (menuRow.childCount < above.size) {
            menuRow.addView(layoutInflater.inflate(R.layout.item_menu, menuRow, false).apply {
                id = MENU_IDS.getOrElse(menuRow.childCount) { View.generateViewId() }
            })
        }
        menuRow.children.zip(above.asSequence()).forEach { (button, path) ->
            (button as TextView).text = chosen.getOrNull(path.size)
                ?: if (path.isEmpty()) getString(R.string.site_menu) else getString(R.string.all_of, path.last())
            button.setOnClickListener { showEntries(button, path) }
        }
    }

    private fun entriesBelow(path: List<String>) = if (path.isEmpty()) menu.entries else menu.find(path)?.children.orEmpty()

    private fun showEntries(button: View, path: List<String>) {
        PopupMenu(this, button).apply {
            entriesBelow(path).forEachIndexed { position, entry ->
                menu.add(0, position, position, entry.title).apply {
                    isChecked = entry.title == chosen.getOrNull(path.size)
                    setOnMenuItemClickListener { choose(path + entry.title); true }
                }
            }
            menu.setGroupCheckable(0, true, true)
            show()
        }
    }

    /** Marks the category that the page belongs to, if that is known. A video leaves the one it was opened from. */
    private fun markCategory(url: String) {
        if (menu.find(chosen)?.url?.let { SiteMenu.isSamePage(it, url) } != true) menu.pathOf(url)?.let { chosen = it }
        showMenu()
    }

    private fun choose(path: List<String>) {
        val entry = menu.find(path) ?: return
        stopResolving(resume = false)
        chosen = path
        showMenu()
        val url = entry.url
        // Within the page that is open, the site only has to change the list, rather than load all of itself again.
        val here = pageMenu.takeIf { path.size == 1 && pageUrl == menuUrl && !requested }?.firstOrNull { it.title == path[0] }
        if (here != null && here.url == null && (url == null || !SiteMenu.isSamePage(url, pageUrl.orEmpty()))) {
            return clickEntry(path, here)
        }
        if (url != null) return enter(path, url)
        if (!isWholeMenu) return clickEntry(path, entry)
        resolving = true
        opened = null
        appending = false
        clearPage()
        menuReader.resolve(path) { found ->
            resolving = false
            if (found != null) {
                learn(path, found)
                enter(path, found)
            } else if (entry.children.isNotEmpty()) {
                // The heading leads nowhere itself.
                choose(path + entry.children.first().title)
            } else {
                if (!enterFromPage(path)) toast(getString(R.string.no_videos))
                startReading()
            }
        }
    }

    private fun stopResolving(resume: Boolean = true) {
        if (!resolving) return
        resolving = false
        menuReader.cancel()
        if (resume) startReading()
    }

    private fun enter(path: List<String>, url: String) {
        open(url)
        entered = path
    }

    private fun learn(path: List<String>, url: String) {
        // Sites lead home from what they do not show to phones, which says nothing about the entry.
        if (!isWholeMenu || isHome(url)) return
        menu = menu.withAddress(path, url)
        menus.save(start, menu)
    }

    /** The entry of the page's own menu with the same title, unless that is the title of several categories. */
    private fun entryOfPage(path: List<String>): MenuEntry? {
        val title = path.last()
        val alike = menu.entries.flatMap { listOf(it) + it.children }.count { it.title == title }
        if (isWholeMenu && path.size > 1 && alike > 1) return null
        // The page for phones may name it differently, such as "Live" for "Live channels".
        return pageMenu.flatMap { listOf(it) + it.children }.firstOrNull { it.title == title }
            ?: pageMenu.firstOrNull { it.title.length > 1 && it.title in title }.takeIf { isWholeMenu }
    }

    /** Goes back to the page last seen with a menu, to click the category there. */
    private fun enterFromPage(path: List<String>): Boolean {
        val url = menuUrl ?: return false
        if (entryOfPage(path) == null) return false
        open(url)
        wanted = path
        return true
    }

    private fun clickEntry(path: List<String>, entry: MenuEntry) {
        entry.url?.let { return open(it) }
        opened = null
        video = null
        playWhenFound = false
        appending = false
        awaitChange()
        // Before the click, as the page may be gone by the time that its result comes.
        clicked = path
        parser.runTap(pageTools.clickScript(entry)) { found ->
            if (isDestroyed) return@runTap
            if (found == "true") return@runTap startReading()
            if (clicked == path) clicked = null
            // The page may have changed to one without this menu. Then go back to where it was.
            if (!enterFromPage(path)) startReading()
        }
    }

    /** Some sites send phones from a category's address to their home page. There, its own menu still leads on. */
    private fun onWentTo(url: String) {
        pageLog.add(url)
        val key = WatchHistory.pageKey(url)
        video?.let { videoOfPage[key] = it } ?: run { video = videoOfPage[key] }
        clicked?.let { path ->
            if (url == menuUrl) return@let
            clicked = null
            learn(path, url)
        }
        val path = entered
        val asked = path?.let { menu.find(it)?.url }
        if (asked != null && isHome(url) && !isHome(asked)) {
            entered = null
            // Whether this page has it shows once its menu is read. The one known is still of the page before.
            wanted = path
        }
        markCategory(url)
    }

    private fun isHome(url: String) = url.trimEnd('/') == start.trimEnd('/')

    /** Once per visit, after the first list is there, so as not to slow that down. */
    private fun readWholeMenuOnce() {
        if (askedForWholeMenu || READS - readsLeft < READS_BEFORE_MENU || (videos.isEmpty() && !isSettled())) return
        askedForWholeMenu = true
        if (!isWholeMenu && firstMenu?.hasSubmenus == true) return
        menuReader.read { whole ->
            if (whole == null || isDestroyed) return@read
            menu = whole.withAddressesOf(if (isWholeMenu) menu else SiteMenu(emptyList()))
            isWholeMenu = true
            menus.save(start, menu)
            pageUrl?.let(::markCategory)
        }
    }

    // ---- Addresses ----

    private fun copyAddress() {
        pageUrl?.let(::copy)
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.page_addresses), text))
        toast(getString(R.string.address_copied))
    }

    /** The pages read so far. Choosing one copies its address. */
    private fun showAddresses() {
        val history = pageLog.history
        val labels = history.pages.map { listOf(it.title, Uri.decode(it.url)).filter(String::isNotEmpty).joinToString("\n") }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.page_addresses)
            .setItems(labels.toTypedArray()) { _, index -> copy(history.pages[index].url) }
            .setPositiveButton(R.string.copy_all) { _, _ -> copy(history.toText()) }
            .setNeutralButton(R.string.clear) { _, _ -> pageLog.clear() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Reads the menu when asked rather than on page load, as many sites build it late by script. */
    private fun openSiteMenu() {
        if (isWholeMenu) return showSiteMenu(this, getString(R.string.site_menu), menu.entries, onChosen = ::choose)
        parser.run(pageTools.menuScript(parser.site)) { result ->
            if (isFinishing) return@run
            val entries = pageTools.parseMenu(result)
            if (entries.isEmpty()) {
                toast(getString(R.string.no_menu))
            } else {
                pageMenu = entries
                menu = SiteMenu(entries)
                showMenu()
                showSiteMenu(this, getString(R.string.site_menu), entries, onChosen = ::choose)
            }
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
        val order = StreamQueue.playbackOrder(streams.values, chosen)
        nextEpisode = playingEpisode()?.let { page?.episodeAfter(it) }
        PlayerActivity.onNext = goOn
        val nextTitle = nextEpisode?.let { episodeTitle(video?.title ?: page?.title.orEmpty(), it) }
        startActivity(PlayerActivity.intent(this, playingTitle(), order, playingKeys(), nextTitle, parser::cookiesFor))
        if (goingOn) {
            goingOn = false
            pauseReading()
        }
    }

    /** Finds the next episode behind the player, which waits for it. Returns whether there is one. */
    private fun openNextEpisode(): Boolean {
        val next = nextEpisode ?: return false
        nextEpisode = null
        goingOn = true
        parser.resume()
        openVideo(next, isEpisode = true)
        return true
    }

    override fun onPause() {
        pauseReading()
        super.onPause()
    }

    private fun pauseReading() {
        parser.pause()
        if (lazyMenuReader.isInitialized()) menuReader.pause()
        handler.removeCallbacks(readPage)
    }

    override fun onResume() {
        super.onResume()
        // The player was closed before the next episode was found, so it should not open again by itself.
        if (goingOn) playWhenFound = false
        goingOn = false
        showWatched()
        parser.resume()
        if (lazyMenuReader.isInitialized()) menuReader.resume()
        if (pageUrl != null) startReading()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        parser.save(outState)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (PlayerActivity.onNext === goOn) PlayerActivity.onNext = null
        parser.close()
        if (lazyMenuReader.isInitialized()) menuReader.close()
        super.onDestroy()
    }

    // ---- From the parser ----

    override fun onPageRequested() {
        requested = true
        clearPage()
    }

    override fun onPageStarted(url: String) {
        if (!requested) clearPage()
        hasLoaded = true
        requested = false
        pageUrl = url
        onWentTo(url)
        startReading()
    }

    override fun onAddressChanged(url: String) {
        val before = pageUrl
        if (requested || before == null || before == url) return
        pageUrl = url
        val titles = titlesToLeave()
        // A new path is a new page. Sites also adjust the rest of the address of the same one.
        // After a click in its menu or on a video, though, any change is what was asked for.
        val isNewPath = before.substringBefore('#').substringBefore('?') != url.substringBefore('#').substringBefore('?')
        if (isNewPath || clicked != null || clickedSize != null) {
            clearPage()
            leftTitles = titles
        }
        startReading() // Also for the same page, as a reading of the address before does not lead to another.
        onWentTo(url)
    }

    /**
     * Not for long if only the rest of the address differs, as some sites tell their videos apart by that. What
     * was in the player just now is never the next episode, though. [askedBy] is the page that wants it: the one
     * before still runs, and asks, when Android says that the new one has started.
     */
    private fun isLeftStream(url: String, askedBy: String? = null): Boolean {
        if (goingOn && url in leftStreams) return true
        if (hasLoaded && askedBy != null && askedBy.substringBefore('#') == pageUrl?.substringBefore('#')) return false
        if (SystemClock.uptimeMillis() - leftAt >= LEFT_STREAM_MS) return false
        return leftStreams.any { it.substringBefore('?') == url.substringBefore('?') }
    }

    override fun onStreamFound(stream: DetectedStream) {
        if (isLeftStream(stream.url, stream.headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value)) {
            doubtful[stream.url] = stream
            return
        }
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
        private val MENU_IDS = listOf(R.id.categories, R.id.subcategories)

        /** A new page is read often at first, as that is when its list appears, and then less so. */
        private const val READS = 42
        private const val SLOW_READS = 26
        private const val FAST_READ_MS = 250L
        private const val SLOW_READ_MS = 1000L
        private const val NO_ANSWER_MS = 4000L
        private const val SETTLED_MS = 3000L
        private const val SCROLL_MS = 700L
        private const val LEFT_PAGE_MS = 3000L
        private const val NO_CHANGE_MS = 5000L
        /** How long the page of a video has to stay the same, as episodes or a player may still come. */
        private const val GO_ON_MS = 1000L
        private val TRAILER = Regex("trailer|预告|預告", RegexOption.IGNORE_CASE)
        private const val LEFT_STREAM_MS = 15_000L
        private const val READS_BEFORE_MENU = 6
        private const val MENU_KEPT_MS = 24 * 60 * 60 * 1000L

        fun intent(context: Context, url: String): Intent =
            Intent(context, BrowserActivity::class.java).putExtra(URL, url)
    }
}
