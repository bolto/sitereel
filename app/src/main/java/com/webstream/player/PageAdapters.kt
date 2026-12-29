package com.webstream.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.webstream.shared.PageLink

class ViewHolder(view: View) : RecyclerView.ViewHolder(view)

private fun ViewGroup.inflate(layout: Int) = LayoutInflater.from(context).inflate(layout, this, false)

/** Loads a website's picture with the headers it would get from a browser, as some sites check them. */
private fun ImageView.show(url: String?, headers: Map<String, String>) = load(url) {
    httpHeaders(NetworkHeaders.Builder().apply { headers.forEach { (name, value) -> set(name, value) } }.build())
}

/** The videos of a page, as cards. */
class VideosAdapter(
    private val imageHeaders: () -> Map<String, String>,
    private val onChosen: (PageLink) -> Unit,
) : ListAdapter<PageLink, ViewHolder>(ByUrl) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(parent.inflate(R.layout.item_video))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val video = getItem(position)
        holder.itemView.findViewById<TextView>(R.id.name).text = video.title
        holder.itemView.findViewById<ImageView>(R.id.image).show(video.image, imageHeaders())
        holder.itemView.setOnClickListener { onChosen(video) }
    }

    private object ByUrl : DiffUtil.ItemCallback<PageLink>() {
        override fun areItemsTheSame(old: PageLink, new: PageLink) = old.url == new.url
        override fun areContentsTheSame(old: PageLink, new: PageLink) = old == new
    }
}

/** What is shown above the cards on the page of a video. */
data class WatchState(
    val title: String,
    val image: String?,
    val searching: Boolean,
    val streamCount: Int,
    val episodes: List<PageLink>,
)

/** Shows [state], or nothing while it is null. */
class WatchAdapter(
    private val imageHeaders: () -> Map<String, String>,
    private val onPlay: () -> Unit,
    private val onChooseStream: () -> Unit,
    private val onEpisode: (PageLink) -> Unit,
) : RecyclerView.Adapter<ViewHolder>() {

    var state: WatchState? = null
        set(value) {
            val old = field
            if (old == value) return
            field = value
            when {
                old == null -> notifyItemInserted(0)
                value == null -> notifyItemRemoved(0)
                else -> notifyItemChanged(0, Unit)
            }
        }

    override fun getItemCount() = if (state == null) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(parent.inflate(R.layout.item_watch))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val state = state ?: return
        val view = holder.itemView
        view.findViewById<ImageView>(R.id.poster).show(state.image, imageHeaders())
        view.findViewById<TextView>(R.id.video_title).text = state.title
        view.findViewById<View>(R.id.finding).isVisible = state.searching
        view.findViewById<View>(R.id.play_video).apply {
            isVisible = !state.searching
            setOnClickListener { onPlay() }
        }
        view.findViewById<TextView>(R.id.status).apply {
            isVisible = state.streamCount == 0
            setText(if (state.searching) R.string.finding_video else R.string.no_stream)
        }
        view.findViewById<TextView>(R.id.choose).apply {
            isVisible = state.streamCount > 1
            text = context.getString(R.string.choose_stream)
            setOnClickListener { onChooseStream() }
        }
        view.findViewById<View>(R.id.episodes_label).isVisible = state.episodes.isNotEmpty()
        view.findViewById<ChipGroup>(R.id.episodes).showChips(state.episodes, { it.title }, onEpisode)
    }
}

/** Replaces the group's chips, unless they already show the same items. */
fun <T> ChipGroup.showChips(items: List<T>, title: (T) -> String, onChosen: (T) -> Unit) {
    if (tag == items) return
    tag = items
    removeAllViews()
    items.forEach { item ->
        addView(Chip(context).apply {
            text = title(item)
            setOnClickListener { onChosen(item) }
        })
    }
}
