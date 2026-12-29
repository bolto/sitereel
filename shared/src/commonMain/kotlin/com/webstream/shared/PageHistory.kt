package com.webstream.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A web page that the app has read. */
@Serializable
data class VisitedPage(val url: String, val title: String = "")

/** The latest pages read, newest first and each once, for opening them in a browser too. */
@Serializable
data class PageHistory(val pages: List<VisitedPage> = emptyList()) {

    /** The page may still be without a title, and be added again with it. */
    fun with(page: VisitedPage): PageHistory {
        val known = pages.firstOrNull { it.url == page.url }
        val named = if (page.title.isEmpty() && known != null) known else page
        return PageHistory((listOf(named) + pages.filter { it.url != page.url }).take(MOST))
    }

    /** One page a line. */
    fun toText(): String = pages.joinToString("\n") { "${it.url}\t${it.title}".trim() }

    fun serialize(): String = Json.encodeToString(this)

    companion object {
        const val MOST = 200

        fun parse(text: String?): PageHistory = try {
            text?.let { Json.decodeFromString<PageHistory>(it) } ?: PageHistory()
        } catch (_: IllegalArgumentException) {
            PageHistory()
        }
    }
}
