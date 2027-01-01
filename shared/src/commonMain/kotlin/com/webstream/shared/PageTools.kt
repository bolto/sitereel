package com.webstream.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** An entry in a website's own menu, such as a genre, with any submenu below it. */
@Serializable
data class MenuEntry(
    /** Identifies the entry to [PageTools.clickScript] until the menu is read again. */
    val index: Int,
    val title: String,
    /** Where it leads, or null if the page handles it in script and it has to be clicked. */
    val url: String?,
    val children: List<MenuEntry> = emptyList(),
)

/** A link on a page: a video with its picture, or an episode. */
@Serializable
data class PageLink(
    val title: String,
    /** Unique on its page, but only an address that can be loaded if not [scripted]. */
    val url: String,
    val image: String? = null,
    /** Whether the page opens it by script, so that it needs [PageTools.openCardScript]. */
    val scripted: Boolean = false,
)

/** A button for a page of a list, which the website opens by script. */
@Serializable
data class ListPage(
    /** Its number, or "…" for some in between. Empty if it is a [step]. */
    val title: String,
    /** For [PageTools.openCardScript], as of a [PageLink]. */
    val url: String,
    /** -1 for the previous page and 1 for the next, or else 0. */
    val step: Int = 0,
    val current: Boolean = false,
)

private val NUMBER = Regex("[0-9]+")
private val EPISODE_NAME = Regex("(更新[至到])?第\\s*[0-9]+\\s*[集话話回期]|\\b(ep|episode)\\.?\\s*[0-9]+\\b", RegexOption.IGNORE_CASE)

/**
 * What to call an episode. [series] may be the title of a page that still names another episode, or be
 * empty if it is not known.
 */
fun episodeTitle(series: String, episode: PageLink): String {
    val name = series.replace(EPISODE_NAME, " ").replace(Regex("\\s+"), " ").trim { it in " -–—·|:：,，" }
    return if (name.isEmpty()) episode.title else "$name · ${episode.title}"
}

/** What a web page offers, for showing it natively. */
@Serializable
data class PageContent(
    val url: String,
    val title: String,
    val videos: List<PageLink> = emptyList(),
    val episodes: List<PageLink> = emptyList(),
    /** Whether [episodes] is only a part so far, as the page shows the others when asked. They follow in a moment. */
    val gathering: Boolean = false,
    /** The title of the episode that is open, if the page marks it. */
    val episode: String? = null,
    /** The following page of the same list, if there is one. */
    val next: String? = null,
    /** The pages of the list, if they have no address of their own. */
    val pages: List<ListPage> = emptyList(),
    /** Whether the page itself plays a video, rather than only listing some. */
    val hasPlayer: Boolean = false,
    /** What opens the player, on the page of a single video that has it on another page. */
    val play: PageLink? = null,
    /** Addresses found in the page's video elements. */
    val media: List<String> = emptyList(),
    /** Grows and shrinks with the page, which shows whether it is still changing. */
    val size: Int = 0,
) {
    /** Whether the page is that of a series. Mere numbers could also be the pages of a list. */
    val isSeries get() = episodes.any { episode -> !episode.title.all(Char::isDigit) }

    /**
     * The episode to play after [current], or null if that is the last. Goes by their numbers, as some sites
     * list the latest first, or list all episodes once more for each source.
     */
    fun episodeAfter(current: PageLink): PageLink? {
        val number = numberOf(current) ?: return null
        val index = episodes.indexOfFirst { it.url == current.url }
        // Some pages show the open episode as mere text, so that it is not among the links.
        val near = if (index < 0) episodes else listOfNotNull(episodes.getOrNull(index + 1), episodes.getOrNull(index - 1))
        return near.filter { (numberOf(it) ?: 0) > number }.minByOrNull { numberOf(it) ?: 0 }
    }

    private fun numberOf(episode: PageLink): Int? = NUMBER.find(episode.title)?.value?.toIntOrNull()
}

/**
 * Builds the JavaScript that reads and drives the website: its videos, menus and search box. The app runs
 * each script in its web view. [source] is the text of page_tools.js.
 */
class PageTools(source: String) {

    private val tools = source.trim()

    /** Gives a result for [parseMenu]. */
    fun menuScript(site: Site?): String = "$tools.menu(${literal(site?.menuSelector)})"

    /** Gives true if the entry was still there to click. */
    fun clickScript(entry: MenuEntry): String = "$tools.click(${entry.index}, ${literal(entry.title)})"

    /** Gives true if the page has a search box. */
    fun searchScript(query: String, site: Site?): String =
        "$tools.search(${literal(query)}, ${literal(site?.searchSelector)})"

    /** Gives a result for [parsePage]. */
    fun pageScript(): String = "$tools.page()"

    /** Opens a scripted link. Gives true if it was still there. */
    fun openCardScript(link: PageLink): String = openCardScript(link.url)

    fun openCardScript(url: String): String = "$tools.openCard(${literal(url)})"

    /** Starts the page's own player, silently, so that it requests its stream. */
    fun playScript(): String = "$tools.play()"

    /** Makes pages that load as they are scrolled add more videos. */
    fun moreScript(): String = "$tools.more()"

    /** Goes to [url] without leaving the current page in the history. */
    fun replaceScript(url: String): String = "location.replace(${literal(url)})"

    /** Accepts the same forms as [parseMenu]. Gives null for anything unusable. */
    fun parsePage(result: String?): PageContent? = parse(result)

    /**
     * Accepts JSON, or JSON wrapped in a string literal: Android's web view adds that wrapping
     * and iOS's does not. Anything unusable counts as an empty menu.
     */
    fun parseMenu(result: String?): List<MenuEntry> = parse<List<MenuEntry>>(result).orEmpty()

    private inline fun <reified T> parse(result: String?): T? = try {
        val element = Json.parseToJsonElement(result ?: "null")
        val text = (element as? JsonPrimitive)?.contentOrNull ?: element.toString()
        Json.decodeFromString<T?>(text)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun literal(text: String?): String = JsonPrimitive(text).toString()
}
