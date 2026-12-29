package com.webstream.player

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import android.widget.ImageView
import coil3.load
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.ln

/** Holds a picture at a fixed shape, with a placeholder behind it until the picture has loaded. */
class PictureFrame(context: Context, attributes: AttributeSet?) : FrameLayout(context, attributes) {

    /** Width divided by height. */
    var ratio = WIDE
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    init {
        setBackgroundResource(R.drawable.picture_background)
        clipToOutline = true
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val height = (MeasureSpec.getSize(widthSpec) / ratio).toInt()
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }

    /**
     * Loads a website's picture into [view], which this frame holds, with the headers it would get
     * from a browser, as some sites check them. Tells [onShape] the shape that the picture has.
     */
    fun show(view: ImageView, url: String?, headers: Map<String, String>, onShape: (Float) -> Unit = {}) {
        // Also what tells the picture's loader to fill the frame, so it is set before loading.
        view.scaleType = ImageView.ScaleType.CENTER_CROP
        view.background = null
        view.load(url) {
            httpHeaders(NetworkHeaders.Builder().apply { headers.forEach { (name, value) -> set(name, value) } }.build())
            listener(onSuccess = { _, result ->
                val shape = result.image.width / result.image.height.coerceAtLeast(1).toFloat()
                // Trimming the edges looks tidy, but a poster in a wide frame would lose its title.
                if (differs(shape, ratio)) view.scaleType = ImageView.ScaleType.FIT_CENTER
                // Hides the placeholder, which would show through a transparent picture.
                view.setBackgroundColor(MaterialColors.getColor(view, MaterialR.attr.colorSurfaceContainerHighest))
                onShape(shape)
            })
        }
    }

    companion object {
        const val WIDE = 16f / 9
        private const val POSTER = 2f / 3
        private const val MOST_TRIMMED = 1.36f

        private fun distance(a: Float, b: Float) = abs(ln(a / b))

        private fun differs(a: Float, b: Float) = distance(a, b) > ln(MOST_TRIMMED)

        /** The usual shape that suits most of [pictures]. */
        fun shapeFor(pictures: Collection<Float>): Float {
            val middle = pictures.sorted()[pictures.size / 2]
            return listOf(POSTER, 1f, 4f / 3, WIDE).minBy { distance(it, middle) }
        }
    }
}
