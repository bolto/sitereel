package com.webstream.player

import android.content.Context
import androidx.core.content.edit
import com.webstream.shared.SiteMenu

/** Keeps each website's whole menu, with the addresses found so far, so that it is there at once next time. */
class MenuStorage(context: Context) {

    private val prefs = context.getSharedPreferences("menus", Context.MODE_PRIVATE)

    fun load(site: String): SiteMenu? = prefs.getString(site, null)?.let(SiteMenu::parse)

    fun save(site: String, menu: SiteMenu) = prefs.edit { putString(site, menu.serialize()) }
}
