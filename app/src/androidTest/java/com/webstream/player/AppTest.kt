package com.webstream.player

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.webstream.shared.PageHistory
import com.webstream.shared.WatchHistory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import java.util.regex.Pattern

/** Drives the app through its screen, as a user would, against a [TestSite]. */
abstract class AppTest {

    protected val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val context: Context = instrumentation.targetContext
    protected val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val savedSites = SavedSites(context)
    protected lateinit var site: TestSite

    @Before
    fun setUp() {
        // Tests wait for what they need. The screen itself is never idle while a spinner is shown.
        Configurator.getInstance().waitForIdleTimeout = 0
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        savedSites.setAside()
        site = TestSite()
    }

    @After
    fun tearDown() {
        try {
            closeApp()
        } finally {
            savedSites.restore()
            if (::site.isInitialized) {
                forgetTestSite()
                site.close()
            }
        }
    }

    /** Takes the test website out of what the app remembers, and leaves the user's own websites in. */
    private fun forgetTestSite() {
        val menus = context.getSharedPreferences("menus", Context.MODE_PRIVATE)
        menus.edit().apply { menus.all.keys.filter { it.startsWith(site.url) }.forEach(::remove) }.commit()
        val watched = context.getSharedPreferences("watched", Context.MODE_PRIVATE)
        val keys = WatchHistory.parse(watched.getString("watched", null)).keys.filterNot { "127.0.0.1" in it }
        watched.edit().putString("watched", WatchHistory(keys.toSet()).serialize()).commit()
        val pages = context.getSharedPreferences("pages", Context.MODE_PRIVATE)
        val others = PageHistory.parse(pages.getString("pages", null)).pages.filterNot { it.url.startsWith(site.url) }
        pages.edit().putString("pages", PageHistory(others).serialize()).commit()
    }

    // ---- App ----

    protected fun start(intent: Intent) =
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))

    /** Opens the test website's home page and waits for its cards. */
    protected fun openSite(path: String = "") {
        start(BrowserActivity.intent(context, site.url + path))
        await(card("Film 1"))
        // Tests rely on telling the web page's requests from the app's.
        check(site.requests.none { it.path == "/" && it.isFromApp })
    }

    private fun activities(stages: Collection<Stage>): List<Activity> {
        var found = emptyList<Activity>()
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            found = stages.flatMap(monitor::getActivitiesInStage)
        }
        return found
    }

    protected fun recreateActivity() {
        val before = await("an activity in front") { activities(listOf(Stage.RESUMED)).singleOrNull() }
        instrumentation.runOnMainSync(before::recreate)
        await("the activity to be recreated") { activities(listOf(Stage.RESUMED)).singleOrNull { it !== before } }
    }

    private fun closeApp() = await("the app to close") {
        val open = activities(Stage.entries - Stage.DESTROYED)
        instrumentation.runOnMainSync { open.forEach(Activity::finish) }
        true.takeIf { open.isEmpty() }
    }

    // ---- Finding ----

    protected fun text(id: Int, vararg values: Any): String = context.getString(id, *values)

    // By ID wherever possible, as texts may appear more than once.
    protected fun view(id: String): BySelector = By.res(context.packageName, id)
    protected fun card(title: String): BySelector = view("name").text(title)
    protected fun watchedCard(title: String): BySelector = card(title).hasParent(By.hasDescendant(view("watched")))
    protected fun episode(number: Int): BySelector = By.text("Episode $number").hasAncestor(view("episodes"))
    protected fun menuOption(title: String): BySelector = view("title").text(title)
    protected fun dialogItem(title: String): BySelector = By.res("android", "text1").text(title)
    protected val confirmButton: BySelector = By.res("android", "button1")

    // ---- Waiting ----

    /** Checks repeatedly until [condition] gives a result. */
    protected fun <T : Any> await(what: String, condition: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (true) {
            val result = try { condition() } catch (_: StaleObjectException) { null }
            if (result != null) return result
            if (SystemClock.uptimeMillis() > deadline) {
                throw AssertionError("Waited in vain for $what. ${describeScreen()}")
            }
            SystemClock.sleep(POLL_MS)
        }
    }

    protected fun await(selector: BySelector): UiObject2 = await("$selector") { device.findObject(selector) }

    protected fun awaitGone(selector: BySelector) {
        await("$selector to go") { true.takeIf { !device.hasObject(selector) } }
    }

    private fun describeScreen(): String = try {
        "On screen: " + device.findObjects(By.text(Pattern.compile(".+"))).map { it.text }
    } catch (_: StaleObjectException) {
        "The screen was changing."
    }

    // ---- Acting ----

    /** Taps once, when the view has stopped moving: a tap on a passing view would hit another. */
    protected fun tap(selector: BySelector) {
        var before: Rect? = null
        await("$selector to tap") {
            val found = device.findObject(selector)
            val bounds = found?.visibleBounds
            if (bounds != null && bounds == before) found.also(UiObject2::click) else null.also { before = bounds }
        }
    }

    /** Chooses an entry of the website's menu from the dropdown of its level. */
    protected fun chooseCategory(title: String) = chooseFrom("categories", title)
    protected fun chooseSubcategory(title: String) = chooseFrom("subcategories", title)

    private fun chooseFrom(dropdown: String, title: String) {
        openDropdown(dropdown, title)
        tap(menuOption(title))
    }

    /** Checks that the dropdown has the entry, and closes it again. */
    protected fun awaitInDropdown(dropdown: String, title: String) {
        openDropdown(dropdown, title)
        device.pressBack()
        awaitGone(menuOption(title))
    }

    /** Opens it again until the entry is there, as an open one does not change with the menu. */
    private fun openDropdown(dropdown: String, title: String) {
        await("$title in the dropdown $dropdown") {
            tap(view(dropdown))
            val list = device.wait(Until.findObject(By.clazz("android.widget.ListView")), 2_000) ?: return@await null
            if (!device.hasObject(menuOption(title)) && list.isScrollable) list.scrollUntil(Direction.DOWN, Until.hasObject(menuOption(title)))
            if (device.hasObject(menuOption(title))) return@await true
            device.pressBack()
            device.wait(Until.gone(By.clazz("android.widget.ListView")), 2_000)
            null
        }
    }

    protected fun type(selector: BySelector, text: String) {
        await(selector).text = text
        await(selector.text(text))
    }

    /** Scrolls the native list until it shows the view. */
    protected fun scrollTo(selector: BySelector, direction: Direction) {
        await("$selector after scrolling") {
            device.findObject(selector) ?: null.also { device.findObject(view("videos"))?.fling(direction) }
        }
    }

    // ---- Playing ----

    /**
     * Checks that the app's player fetches this video, and nothing else, and that it advances. The
     * site only serves it with the right headers.
     */
    protected fun assertPlays(video: String, episode: Int) {
        assertAdvances()
        val inBrowser = site.requests.filter { !it.isFromApp && it.path.startsWith("/media/") }
        assertTrue("Video loaded by the browser engine: ${inBrowser.map { it.path }}", inBrowser.isEmpty())
        val fetched = site.requests.filter { it.isFromApp && it.path.startsWith("/media/") }
        assertEquals(setOf(site.mediaPath(video, episode)), fetched.map { it.path }.toSet())
        assertTrue("Refused: ${fetched.map { it.status }}", fetched.all { it.status in 200..206 })
    }

    protected fun assertAdvances() {
        await(view("player"))
        val first = playedSeconds()
        await("the video to advance past $first s") { true.takeIf { playedSeconds() > first } }
    }

    /** The position shown by the player's controls. */
    private fun playedSeconds(): Int = await("the player's position") {
        control("exo_position")?.text?.split(':')?.fold(0) { total, part -> total * 60 + part.toInt() }
    }

    /** One of the player's controls, which hide by themselves. Null if they do not show yet. */
    protected fun control(id: String): UiObject2? = device.findObject(view(id)) ?: run {
        // Their buttons are in the middle, so tap beside those.
        device.findObject(view("player"))?.visibleBounds?.let {
            device.click(it.left + it.width() / 5, it.top + it.height() * 2 / 5)
        }
        device.wait(Until.findObject(view(id)), 2_000)
    }

    /** Leaves the player, and forgets the requests so that the next video can be checked. */
    protected fun leavePlayer() {
        device.pressBack()
        awaitGone(view("player"))
        site.requests.clear()
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val POLL_MS = 100L
    }
}
