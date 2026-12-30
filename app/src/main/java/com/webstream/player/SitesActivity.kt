package com.webstream.player

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import com.webstream.shared.AddSiteError
import com.webstream.shared.Site
import com.webstream.shared.SiteRegistry
import com.webstream.shared.WebAddress

/** The start screen: the list of websites, where the user can add their own. */
class SitesActivity : AppCompatActivity() {

    private lateinit var storage: SiteStorage
    private lateinit var registry: SiteRegistry
    private val adapter = SitesAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sites)
        findViewById<TextView>(R.id.version).text =
            getString(R.string.version, packageManager.getPackageInfo(packageName, 0).versionName)
        storage = SiteStorage(this)
        registry = storage.load()

        val list = findViewById<ListView>(R.id.sites)
        val add = findViewById<View>(R.id.add)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(bars.left, bars.top, bars.right)
            // The list scrolls behind the navigation bar, and far enough to clear the button.
            list.updatePadding(bottom = bars.bottom + resources.getDimensionPixelSize(R.dimen.button_space))
            add.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = bars.bottom + resources.getDimensionPixelSize(R.dimen.screen_margin)
            }
            insets
        }
        list.apply {
            adapter = this@SitesActivity.adapter
            emptyView = this@SitesActivity.findViewById(R.id.no_sites)
            setOnItemClickListener { _, _, position, _ ->
                startActivity(BrowserActivity.intent(this@SitesActivity, registry.all[position].url))
            }
        }
        add.setOnClickListener { showAddDialog() }
    }

    private fun showAddDialog() {
        val content = layoutInflater.inflate(R.layout.dialog_add_site, null)
        val address = content.findViewById<EditText>(R.id.address)
        val addressField = content.findViewById<TextInputLayout>(R.id.address_field)
        val name = content.findViewById<EditText>(R.id.name)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_site)
            .setView(content)
            .setPositiveButton(R.string.add, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        address.doAfterTextChanged { addressField.error = null }
        address.requestFocus()
        // Set here rather than in the builder so that the dialog stays open on a mistake.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val typed = address.text.toString()
            val result = registry.add(typed, name.text.toString())
            result.error?.let { addressField.error = describe(it, typed) }
            result.registry?.let {
                update(it)
                dialog.dismiss()
            }
        }
    }

    private fun describe(error: AddSiteError, typed: String): String = when (error) {
        AddSiteError.INVALID_ADDRESS -> getString(R.string.invalid_address)
        AddSiteError.ALREADY_ADDED -> getString(R.string.site_already_added)
        AddSiteError.NOT_SUPPORTED -> getString(
            R.string.site_not_supported,
            WebAddress.normalize(typed)?.let(WebAddress::displayHostOf),
        )
    }

    private fun confirmRemoval(site: Site, name: String) {
        MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.remove_site_question, name))
            .setPositiveButton(R.string.remove) { _, _ -> update(registry.remove(site)) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** The first letter or character of the name. A code point, as some characters take two chars. */
    private fun monogramOf(name: String): String =
        name.codePoints().filter(Character::isLetterOrDigit).findFirst()
            .let { if (it.isPresent) String(Character.toChars(it.asInt)).uppercase() else "" }

    private fun update(changed: SiteRegistry) {
        registry = changed
        storage.save(changed)
        adapter.notifyDataSetChanged()
    }

    private inner class SitesAdapter : BaseAdapter() {

        override fun getCount() = registry.all.size
        override fun getItem(position: Int) = registry.all[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val view = recycled ?: layoutInflater.inflate(R.layout.item_site, parent, false)
            val site = getItem(position)
            val name = site.nameFor(resources.configuration.locales[0].toLanguageTag())
            view.findViewById<TextView>(R.id.name).text = name
            view.findViewById<TextView>(R.id.monogram).text = monogramOf(name)
            view.findViewById<TextView>(R.id.host).text = WebAddress.displayHostOf(site.url)
            view.findViewById<View>(R.id.remove).apply {
                isVisible = site in registry.added
                contentDescription = getString(R.string.remove_site, name)
                setOnClickListener { confirmRemoval(site, name) }
            }
            return view
        }
    }
}
