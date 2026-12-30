package com.webstream.player

import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as MaterialR
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.webstream.shared.ListPage
import com.webstream.shared.PageLink

class ViewHolder(view: View) : RecyclerView.ViewHolder(view)

private fun ViewGroup.inflate(layout: Int) = LayoutInflater.from(context).inflate(layout, this, false)

/** The videos of a page, as cards. All have the same shape, taken from the first pictures that load. */
class VideosAdapter(
    private val imageHeaders: () -> Map<String, String>,
    private val onShapeChanged: () -> Unit,
    private val onChosen: (PageLink) -> Unit,
) : ListAdapter<PageLink, ViewHolder>(ByUrl) {

    /** Tells which videos to show as played already. */
    var isWatched: (PageLink) -> Boolean = { false }
        set(value) {
            field = value
            notifyItemRangeChanged(0, itemCount, Unit) // With a payload, so that the pictures do not blink.
        }

    /** Width divided by height, for all pictures. */
    var shape = PictureFrame.WIDE
        private set

    /** The shapes of the first pictures of this list, keyed by URL. */
    private val shapes = HashMap<String, Float>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(parent.inflate(R.layout.item_video))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val video = getItem(position)
        showWatched(holder.itemView, isWatched(video))
        holder.itemView.findViewById<TextView>(R.id.name).text = video.title
        holder.itemView.findViewById<PictureFrame>(R.id.frame).apply {
            ratio = shape
            show(findViewById(R.id.image), video.image, imageHeaders()) { onPictureLoaded(video.url, it) }
        }
        holder.itemView.setOnClickListener { onChosen(video) }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: List<Any>) =
        if (payloads.isEmpty()) onBindViewHolder(holder, position)
        else showWatched(holder.itemView, isWatched(getItem(position)))

    /** Greyed as well as labelled, so that it does not rely on colour alone. */
    private fun showWatched(card: View, watched: Boolean) {
        // Over the picture, as a see-through picture would show the placeholder behind it.
        card.findViewById<View>(R.id.image).foreground = if (!watched) null else
            ColorDrawable(MaterialColors.compositeARGBWithAlpha(MaterialColors.getColor(card, MaterialR.attr.colorSurface), WATCHED_ALPHA))
        card.findViewById<TextView>(R.id.watched).apply {
            isVisible = watched
            if (watched) showCheck()
        }
        card.findViewById<TextView>(R.id.name).setTextColor(
            if (watched) card.context.getColor(R.color.watched_title)
            else MaterialColors.getColor(card, MaterialR.attr.colorOnSurface)
        )
    }

    private fun TextView.showCheck() {
        if (compoundDrawablesRelative[0] != null) return
        val check = AppCompatResources.getDrawable(context, R.drawable.ic_check)?.mutate() ?: return
        val size = (textSize * 1.2f).toInt()
        check.setBounds(0, 0, size, size)
        check.setTint(currentTextColor)
        setCompoundDrawablesRelative(check, null, null, null)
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
        const val WATCHED_ALPHA = 140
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
    /** Whether the page has been asked for its stream. */
    val tried: Boolean,
    /** Whether the page may have something to play. */
    val canPlay: Boolean,
    val searching: Boolean,
    val streamCount: Int,
    val episodes: List<PageLink>,
    /** The address of the page, or else the title of the episode, tells which one is open. */
    val url: String?,
    val episode: String?,
    val watchedEpisodes: Set<PageLink>,
)

/** Shows [state], or nothing while it is null. */
class WatchAdapter(
    private val imageHeaders: () -> Map<String, String>,
    private val onPlay: () -> Unit,
    private val onChooseStream: () -> Unit,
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
            isVisible = !state.searching && state.canPlay
            setOnClickListener { onPlay() }
        }
        view.findViewById<TextView>(R.id.status).apply {
            isVisible = state.streamCount == 0 && (state.searching || state.tried)
            setText(if (state.searching) R.string.finding_video else R.string.no_stream)
        }
        view.findViewById<TextView>(R.id.choose).apply {
            isVisible = state.streamCount > 1
            setOnClickListener { onChooseStream() }
        }
        view.findViewById<View>(R.id.episodes_label).isVisible = state.episodes.isNotEmpty()
        showEpisodes(view, state)
    }

    private fun showEpisodes(view: View, state: WatchState) {
        val open = state.episodes.indexOfFirst { it.url == state.url || it.title == state.episode }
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
            children.zip(ranges.getOrNull(range).orEmpty().asSequence()).forEach { (chip, episode) ->
                showWatched(chip as Chip, episode, episode in state.watchedEpisodes)
            }
        }
    }

    private fun showWatched(chip: Chip, episode: PageLink, watched: Boolean) {
        chip.isActivated = watched
        if (watched && chip.chipIcon == null) {
            chip.setChipIconResource(R.drawable.ic_check)
            chip.chipIconTint = chip.textColors
        }
        chip.isChipIconVisible = watched
        chip.contentDescription =
            if (watched) chip.context.getString(R.string.watched_episode, episode.title) else null
    }

    /** "12" for "第12集" or "Ep. 12". */
    private fun numberOf(episode: PageLink) = episode.title.filter(Char::isDigit).ifEmpty { episode.title }

    private companion object {
        const val RANGE = 30
    }
}

/** The pages of a list, below its videos. Shows nothing while there are none. */
class PagesAdapter(private val onChosen: (ListPage) -> Unit) : RecyclerView.Adapter<ViewHolder>() {

    var pages: List<ListPage> = emptyList()
        set(value) {
            val old = field
            if (old == value) return
            field = value
            when {
                old.isEmpty() -> notifyItemInserted(0)
                value.isEmpty() -> notifyItemRemoved(0)
                else -> notifyItemChanged(0, Unit)
            }
        }

    override fun getItemCount() = if (pages.isEmpty()) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(parent.inflate(R.layout.item_pages))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.itemView.findViewById<ChipGroup>(R.id.pages).apply {
            showChips(pages, { if (it.step < 0) "‹" else if (it.step > 0) "›" else it.title }, onChosen)
            selectChip(pages.indexOfFirst { it.current })
            children.zip(pages.asSequence()).forEach { (chip, page) ->
                chip.contentDescription = when {
                    page.step < 0 -> context.getString(R.string.previous_page)
                    page.step > 0 -> context.getString(R.string.next_page)
                    else -> null
                }
            }
        }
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
