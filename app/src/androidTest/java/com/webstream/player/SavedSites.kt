package com.webstream.player

import android.content.Context
import android.content.SharedPreferences

/**
 * Keeps the device's own site list safe while tests change it. The copy is on disk, so if a run is
 * killed halfway, the next one puts the list back.
 */
class SavedSites(private val context: Context) {

    private val sites = context.getSharedPreferences("sites", Context.MODE_PRIVATE)

    /** Leaves an empty list. */
    fun setAside() {
        restore()
        val copy = context.getSharedPreferences(COPY, Context.MODE_PRIVATE)
        copyAll(sites, copy)
        check(copy.edit().putBoolean(COMPLETE, true).commit())
        check(sites.edit().clear().commit())
    }

    fun restore() {
        val copy = context.getSharedPreferences(COPY, Context.MODE_PRIVATE)
        if (!copy.contains(COMPLETE)) return
        copyAll(copy, sites)
        context.deleteSharedPreferences(COPY)
    }

    private fun copyAll(from: SharedPreferences, to: SharedPreferences) {
        val editor = to.edit().clear()
        // Fails before anything is lost, should the app ever save another type here.
        (from.all - COMPLETE).forEach { (key, value) -> editor.putString(key, value as String) }
        check(editor.commit())
    }

    private companion object {
        const val COPY = "sites_set_aside_by_tests"
        const val COMPLETE = "complete"
    }
}
