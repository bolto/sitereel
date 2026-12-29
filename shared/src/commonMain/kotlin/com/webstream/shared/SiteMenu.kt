package com.webstream.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A website's whole menu, with the addresses of its entries as far as they are known. An entry is told
 * apart by its path, the titles from the top down, as the same genre is often below several headings.
 */
@Serializable
data class SiteMenu(val entries: List<MenuEntry>, val readAt: Long = 0) {

    val hasSubmenus get() = entries.any { it.children.isNotEmpty() }

    fun find(path: List<String>): MenuEntry? {
        var found: MenuEntry? = null
        var level = entries
        for (title in path) {
            found = level.firstOrNull { it.title == title } ?: return null
            level = found.children
        }
        return found
    }

    /** The path of the entry that leads to this address, or null if none is known to. */
    fun pathOf(url: String): List<String>? = entries.firstNotNullOfOrNull { pathOf(url, it) }

    private fun pathOf(url: String, entry: MenuEntry): List<String>? =
        if (entry.url != null && isSamePage(entry.url, url)) listOf(entry.title)
        else entry.children.firstNotNullOfOrNull { pathOf(url, it) }?.let { listOf(entry.title) + it }

    fun withAddress(path: List<String>, url: String): SiteMenu = copy(entries = withAddress(entries, path, url))

    private fun withAddress(level: List<MenuEntry>, path: List<String>, url: String): List<MenuEntry> {
        val position = level.indexOfFirst { it.title == path.firstOrNull() }
        if (position < 0) return level
        val entry = level[position]
        val changed =
            if (path.size == 1) entry.copy(url = url)
            else entry.copy(children = withAddress(entry.children, path.drop(1), url))
        return level.toMutableList().also { it[position] = changed }
    }

    /**
     * Without addresses that several entries share, but for the first of them. Only one can be right, and
     * a site that sends the others to its home page would make them all seem to lead there.
     */
    fun withoutSharedAddresses(): SiteMenu {
        val seen = HashSet<String>()
        fun clean(level: List<MenuEntry>): List<MenuEntry> = level.map { entry ->
            val url = entry.url?.takeIf { seen.add(pageOf(it)) }
            entry.copy(url = url, children = clean(entry.children))
        }
        return copy(entries = clean(entries))
    }

    /** With the addresses that [older] knew and that this menu, read anew, does not. */
    fun withAddressesOf(older: SiteMenu): SiteMenu = copy(entries = withAddressesOf(entries, older.entries))

    private fun withAddressesOf(level: List<MenuEntry>, older: List<MenuEntry>): List<MenuEntry> = level.map { entry ->
        val before = older.firstOrNull { it.title == entry.title } ?: return@map entry
        entry.copy(url = entry.url ?: before.url, children = withAddressesOf(entry.children, before.children))
    }

    fun serialize(): String = Json.encodeToString(this)

    companion object {
        /** Null if the text is not one, as when it is from another version of the app. */
        fun parse(text: String): SiteMenu? = try {
            Json.decodeFromString<SiteMenu>(text)
        } catch (_: IllegalArgumentException) {
            null
        }

        /** Whether two addresses are the same but for the place within the page, and a slash at the end. */
        fun isSamePage(one: String, other: String): Boolean = pageOf(one) == pageOf(other)

        private fun pageOf(url: String) = url.substringBefore('#').trimEnd('/')
    }
}
