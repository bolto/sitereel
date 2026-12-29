package com.webstream.player

import android.content.Context
import androidx.core.content.edit
import com.webstream.shared.WatchHistory

/** Keeps which videos have played, on the device only. */
class WatchLog(context: Context) {

    private val prefs = context.getSharedPreferences("watched", Context.MODE_PRIVATE)

    /** Read anew each time, as the player adds to it while a list is open behind it. */
    val history get() = WatchHistory.parse(prefs.getString(WATCHED, null))

    fun add(keys: Collection<String>) = prefs.edit { putString(WATCHED, history.with(keys).serialize()) }

    fun clear() = prefs.edit { clear() }

    private companion object {
        const val WATCHED = "watched"
    }
}
