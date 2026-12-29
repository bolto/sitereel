package com.webstream.player

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.webstream.shared.MenuEntry

/** Shows a website's menu as a list. An entry with a submenu opens another list. */
fun showSiteMenu(context: Context, title: String, entries: List<MenuEntry>, onChosen: (MenuEntry) -> Unit) {
    val labels = entries.map { if (it.children.isEmpty()) it.title else "${it.title}  ›" }
    MaterialAlertDialogBuilder(context)
        .setTitle(title)
        .setItems(labels.toTypedArray()) { _, position ->
            openMenuEntry(context, entries[position], onChosen)
        }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}

/** Chooses the entry, or shows its submenu if it has one. */
fun openMenuEntry(context: Context, entry: MenuEntry, onChosen: (MenuEntry) -> Unit) {
    if (entry.children.isEmpty()) return onChosen(entry)
    // The entry itself is usually a page too, such as "Movies" above its genres.
    val own = entry.copy(title = context.getString(R.string.all_of, entry.title), children = emptyList())
    showSiteMenu(context, entry.title, listOf(own) + entry.children, onChosen)
}
