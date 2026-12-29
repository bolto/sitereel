package com.webstream.player

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.webstream.shared.MenuEntry

/**
 * Shows a website's menu as a list. An entry with a submenu opens another list. Gives the titles that lead
 * to the chosen entry, starting with [above].
 */
fun showSiteMenu(
    context: Context,
    title: String,
    entries: List<MenuEntry>,
    above: List<String> = emptyList(),
    onChosen: (List<String>) -> Unit,
) {
    // The entry above is usually a page too, such as "Movies" above its genres.
    val own = if (above.isEmpty()) emptyList() else listOf(context.getString(R.string.all_of, title))
    val labels = own + entries.map { if (it.children.isEmpty()) it.title else "${it.title}  ›" }
    MaterialAlertDialogBuilder(context)
        .setTitle(title)
        .setItems(labels.toTypedArray()) { _, position ->
            val entry = entries.getOrNull(position - own.size) ?: return@setItems onChosen(above)
            val path = above + entry.title
            if (entry.children.isEmpty()) onChosen(path)
            else showSiteMenu(context, entry.title, entry.children, path, onChosen)
        }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}
