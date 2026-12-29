package com.webstream.player

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import com.webstream.shared.WebAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The start screen. */
class SitesTest : AppTest() {

    @Before
    fun openStartScreen() {
        start(Intent(context, SitesActivity::class.java))
        await(view("add"))
    }

    @Test
    fun listsBuiltInSites() {
        val builtIn = SiteStorage(context).load().builtIn
        assertTrue(builtIn.isNotEmpty())
        builtIn.forEach {
            await(card(it.nameFor(context.resources.configuration.locales[0].toLanguageTag())))
            await(view("host").text(WebAddress.displayHostOf(it.url)!!))
        }
    }

    @Test
    fun addedSiteIsKeptOpensAndCanBeRemoved() {
        tap(view("add"))
        type(view("address"), site.url)
        type(view("name"), "My site")
        tap(confirmButton)
        await(card("My site"))

        recreateActivity()
        tap(card("My site"))
        await(card("Film 1"))
        await(view("title").text("My site"))

        device.pressBack()
        tap(view("remove").desc(text(R.string.remove_site, "My site")))
        tap(confirmButton)
        awaitGone(card("My site"))

        recreateActivity()
        await(view("host"))
        assertFalse(device.hasObject(card("My site")))
    }

    @Test
    fun refusesUnusableAddressesAndKeepsTheDialogOpen() {
        tap(view("add"))
        refuses("https://www.netflix.com/browse", text(R.string.site_not_supported, "www.netflix.com"))
        refuses("not an address", text(R.string.invalid_address))

        // The same dialog still accepts a proper address.
        type(view("address"), site.url)
        tap(confirmButton)
        await(card("127.0.0.1"))
        assertEquals(listOf(site.url), SiteStorage(context).load().added.map { it.url })
    }

    private fun refuses(address: String, message: String) {
        type(view("address"), address)
        tap(confirmButton)
        await("the error \"$message\"") { true.takeIf { shownError() == message } }
        assertTrue(device.hasObject(view("address").text(address)))
        assertTrue(SiteStorage(context).load().added.isEmpty())
    }

    /** The address box's error, which UI Automator does not offer. */
    private fun shownError(): String? = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
        ?.findAccessibilityNodeInfosByViewId("${context.packageName}:id/address")
        ?.firstOrNull()?.error?.toString()
}
