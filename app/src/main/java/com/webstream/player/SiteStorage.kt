package com.webstream.player

import android.content.Context
import androidx.core.content.edit
import com.webstream.shared.SiteCatalog
import com.webstream.shared.SiteRegistry

/** Loads the built-in site list from the app's assets and keeps the user's own in preferences. */
class SiteStorage(private val context: Context) {

    private val prefs = context.getSharedPreferences("sites", Context.MODE_PRIVATE)

    fun load(): SiteRegistry {
        val builtIn = context.assets.open("sites.json").bufferedReader().use { it.readText() }
        val added = prefs.getString(ADDED, null)
        return SiteRegistry(SiteCatalog.parse(builtIn), added?.let(SiteCatalog::parse).orEmpty())
    }

    fun save(registry: SiteRegistry) = prefs.edit { putString(ADDED, SiteCatalog.serialize(registry.added)) }

    private companion object {
        const val ADDED = "added"
    }
}
