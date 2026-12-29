package com.webstream.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.webstream.shared.PageLink

class ViewHolder(view: View) : RecyclerView.ViewHolder(view)

private fun ViewGroup.inflate(layout: Int) = LayoutInflater.from(context).inflate(layout, this, false)

/** The videos of a page, as cards. All have the same shape, taken from the first pictures that load. */
class VideosAdapter(
    private val imageHeaders: () -> Map<String, String>,
    private val onShapeChanged: () -> Unit,
    private val onChosen: (PageLink) -> Unit,
) : ListAdapter<PageLink, ViewHolder>(ByUrl) {

    /** Width divided by height, for all pictures. */
    var shape = PictureFrame.WIDE
        private set

    /** The shapes of the first pictures of this list, keyed by URL. */
    private val shapes = HashMap<String, Float>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(parent.inflate(R.layout.item_video))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val video = getItem(position)
        holder.itemView.findViewById<TextView>(R.id.name).text = video.title
        holder.itemView.findViewById<PictureFrame>(R.id.frame).apply {
            ratio = shape
            show(findViewById(R.id.image), video.image, imageHeaders()) { onPictureLoaded(video.url, it) }
        }
        holder.itemView.setOnClickListener { onChosen(video) }
    }

    override fun onCurrentListChanged(previous: List<PageLink>, current: List<PageLink>) {
        // The shape itself is kept, as the next page of a website is likely to be like the last.
        if (current.isEmpty()) shapes.clear()
    }

    /** Settles after a few pictures, so that the cards do not change while they are being looked through. */
    private fun onPictureLoaded(url: String, pictureShape: Float) {
        if (shapes.size >= MOST_SHAPES || shapes.put(url, pictureShape) != null) return
        if (shapes.size < FEWEST_SHAPES.coerceAtMost(itemCount)) return
        val suited = PictureFrame.shapeFor(shapes.values)
        if (suited == shape) return
        shape = suited
        onShapeChanged()
    }

    private companion object {
        const val FEWEST_SHAPES = 3
        const val MOST_SHAPES = 12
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
    /** The address of the page, which tells which episode is open. */
    val url: String?,
)

/** Shows [state], or nothing while it is null. */
class WatchAdapter(
    private val imageHeaders: () -> Map<String, String>,
    private val onPlay: () -> Unit,
    private val onChooseStream: () -> Unit,
    private val onShowWebPage: () -> Unit,
    private val onEpisode: (PageLink) -> Unit,
) : RecyclerView.Adapter<ViewHolder>() {

    private var episodes: List<PageLink> = emptyList()

    /** Which part of a long list of episodes is shown. */
    private var range = 0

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
        view.findViewById<ImageView>(R.id.poster).let {
            (it.parent as PictureFrame).show(it, state.image, imageHeaders())
        }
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
            setOnClickListener { onChooseStream() }
        }
        view.findViewById<View>(R.id.open_page).apply {
            isVisible = state.streamCount == 0 && !state.searching
            setOnClickListener { onShowWebPage() }
        }
        view.findViewById<View>(R.id.episodes_label).isVisible = state.episodes.isNotEmpty()
        showEpisodes(view, state)
    }

    private fun showEpisodes(view: View, state: WatchState) {
        val open = state.episodes.indexOfFirst { it.url == state.url }
        if (episodes != state.episodes) {
            episodes = state.episodes
            range = open.coerceAtLeast(0) / RANGE
        }
        val ranges = episodes.chunked(RANGE)
        view.findViewById<View>(R.id.episode_ranges_row).isVisible = ranges.size > 1
        view.findViewById<ChipGroup>(R.id.episode_ranges).apply {
            showChips(ranges.withIndex().toList(), { (_, part) -> "${numberOf(part.first())}–${numberOf(part.last())}" }) {
                range = it.index
                notifyItemChanged(0, Unit)
            }
            selectChip(range)
        }
        view.findViewById<ChipGroup>(R.id.episodes).apply {
            showChips(ranges.getOrNull(range).orEmpty(), { it.title }, onEpisode)
            selectChip(open - range * RANGE)
        }
    }

    /** "12" for "第12集" or "Ep. 12". */
    private fun numberOf(episode: PageLink) = episode.title.filter(Char::isDigit).ifEmpty { episode.title }

    private companion object {
        const val RANGE = 30
    }
}

/** Replaces the group's chips, unless they already show the same items. */
fun <T> ChipGroup.showChips(items: List<T>, title: (T) -> String, onChosen: (T) -> Unit) {
    if (tag == items) return
    tag = items
    removeAllViews()
    items.forEach { item ->
        addView((inflate(R.layout.item_chip) as Chip).apply {
            text = title(item)
            setOnClickListener { onChosen(item) }
        })
    }
}

/** Marks the chip at [index] as the current one, and no other. */
fun ChipGroup.selectChip(index: Int) = children.forEachIndexed { position, chip -> chip.isSelected = position == index }
