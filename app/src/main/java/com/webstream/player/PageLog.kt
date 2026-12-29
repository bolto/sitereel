package com.webstream.player

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.webstream.shared.PageHistory
import com.webstream.shared.VisitedPage

/**
 * Keeps the addresses of the latest pages, on the device only. They are also written to the system log:
 * `adb logcat -s WebStreamPage`.
 */
class PageLog(context: Context) {

    private val prefs = context.getSharedPreferences("pages", Context.MODE_PRIVATE)

    var history = PageHistory.parse(prefs.getString(PAGES, null))
        private set

    fun add(url: String, title: String = "") {
        val changed = history.with(VisitedPage(url, title))
        if (changed == history) return
        history = changed
        Log.i(TAG, "$url  $title".trim())
        prefs.edit { putString(PAGES, changed.serialize()) }
    }

    fun clear() {
        history = PageHistory()
        prefs.edit { clear() }
    }

    private companion object {
        const val PAGES = "pages"
        const val TAG = "WebStreamPage"
    }
}
