package com.webstream.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.webstream.shared.DetectedStream
import com.webstream.shared.PlaybackFailure
import com.webstream.shared.StreamQueue
import com.webstream.shared.StreamType
import java.security.cert.CertificateException

/** Plays a video fullscreen, trying the streams found for it in turn until one works. */
@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private lateinit var view: PlayerView
    private lateinit var topBar: View
    private lateinit var failureView: View
    private lateinit var streams: List<DetectedStream>

    /** The site's cookies for each of [streams]. */
    private lateinit var cookies: List<String?>
    private lateinit var queue: StreamQueue
    private var player: ExoPlayer? = null
    private var position = C.TIME_UNSET
    private var playWhenReady = true

    /** Whether the video is in the watch history. It only counts once it plays. */
    private var isMarked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        view = findViewById(R.id.player)
        topBar = findViewById(R.id.top_bar)
        findViewById<TextView>(R.id.title).text = intent.getStringExtra(TITLE)
        failureView = findViewById(R.id.failure)
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener {
            // The controls may still be fading out when a failure is shown, which keeps the bar.
            topBar.isVisible = it == View.VISIBLE || failureView.isVisible
        })
        val padding = topBar.paddingLeft
        ViewCompat.setOnApplyWindowInsetsListener(topBar) { _, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            topBar.updatePadding(left = padding + cutout.left, right = padding + cutout.right)
            insets
        }
        findViewById<View>(R.id.close).setOnClickListener { finish() }
        findViewById<View>(R.id.failure_back).setOnClickListener { finish() }
        findViewById<View>(R.id.failure_retry).setOnClickListener { retry() }
        val given = IntentCompat.getParcelableArrayListExtra(intent, STREAMS, Bundle::class.java).orEmpty()
        streams = given.map(::streamOf)
        cookies = given.map { it.getString(COOKIES) }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.hideSystemBars()
        savedInstanceState?.let {
            position = it.getLong(POSITION, C.TIME_UNSET)
            playWhenReady = it.getBoolean(PLAY_WHEN_READY, true)
        }
        queue = StreamQueue(
            streams,
            savedInstanceState?.getInt(CURRENT) ?: 0,
            savedInstanceState?.getString(FAILURE)?.let(PlaybackFailure::valueOf),
        )
    }

    override fun onStart() {
        super.onStart()
        val failure = queue.failure
        if (failure == null) startPlayer() else showFailure(failure)
    }

    override fun onStop() {
        stopPlayer()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        rememberPosition()
        outState.putLong(POSITION, position)
        outState.putBoolean(PLAY_WHEN_READY, playWhenReady)
        outState.putInt(CURRENT, queue.current)
        outState.putString(FAILURE, queue.failure?.name)
        super.onSaveInstanceState(outState)
    }

    private fun startPlayer() {
        val stream = streams[queue.current]
        val item = MediaItem.Builder()
            .setUri(stream.url)
            .setMimeType(stream.type.mimeType)
            .build()
        val audio = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory(stream, cookies[queue.current])))
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also {
                view.player = it
                it.addListener(PlaybackListener())
                it.setMediaItem(item, position)
                it.playWhenReady = playWhenReady
                it.prepare()
            }
    }

    /** Sends the page's headers, plus the site's cookies to the stream's own host only. */
    private fun dataSourceFactory(stream: DetectedStream, cookies: String?): ResolvingDataSource.Factory {
        val host = Uri.parse(stream.url).host
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(stream.headers)
        return ResolvingDataSource.Factory(http) { spec ->
            if (cookies == null || spec.uri.host != host) spec else spec.withAdditionalHeaders(mapOf("Cookie" to cookies))
        }
    }

    private fun rememberPosition() {
        player?.let {
            playWhenReady = it.playWhenReady
            // Until a stream has loaded, where to start it is still what was remembered before.
            val timeline = it.currentTimeline
            if (timeline.isEmpty || timeline.getWindow(it.currentMediaItemIndex, Timeline.Window()).isPlaceholder) return
            // A live stream should resume at its live edge, not at an old position.
            position = if (it.isCurrentMediaItemLive) C.TIME_UNSET else it.currentPosition
        }
    }

    private fun stopPlayer() {
        rememberPosition()
        view.player = null
        player?.release()
        player = null
    }

    private fun onFailed(cause: PlaybackFailure) {
        stopPlayer()
        if (queue.onFailed(cause)) startPlayer() else queue.failure?.let(::showFailure)
    }

    private fun showFailure(failure: PlaybackFailure) {
        failureView.isVisible = true
        topBar.isVisible = true
        findViewById<TextView>(R.id.failure_text).setText(
            when (failure) {
                PlaybackFailure.PROTECTED -> R.string.failed_protected
                PlaybackFailure.REFUSED -> R.string.failed_refused
                PlaybackFailure.UNSUPPORTED -> R.string.failed_unsupported
                PlaybackFailure.SERVER_ERROR -> R.string.failed_server
                PlaybackFailure.OTHER -> R.string.failed_other
                PlaybackFailure.CONNECTION -> R.string.failed_connection
            }
        )
    }

    private fun retry() {
        failureView.isVisible = false
        topBar.isVisible = false
        queue.retry()
        playWhenReady = true
        startPlayer()
    }

    private fun failureOf(error: PlaybackException): PlaybackFailure {
        val causes = generateSequence(error.cause) { it.cause }
        causes.firstNotNullOfOrNull { it as? HttpDataSource.InvalidResponseCodeException }
            ?.let { return PlaybackFailure.ofHttpStatus(it.responseCode) }
        // Reported as a failed connection, but trying again would not help.
        if (causes.any { it is CertificateException }) return PlaybackFailure.OTHER
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> PlaybackFailure.CONNECTION
            // Usually a web page sent in place of the video.
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> PlaybackFailure.UNSUPPORTED
            in 3000..4999 -> PlaybackFailure.UNSUPPORTED // Reading the container, or decoding.
            in 6000..6999 -> PlaybackFailure.PROTECTED
            else -> PlaybackFailure.OTHER
        }
    }

    private inner class PlaybackListener : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                // Paused for longer than the live stream goes back. Nothing is wrong with it.
                stopPlayer()
                startPlayer()
            } else {
                onFailed(failureOf(error))
            }
        }

        /** Video that cannot be decoded is not an error to the player, which would show a black screen. */
        override fun onTracksChanged(tracks: Tracks) {
            val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            val needed = video.ifEmpty { tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO } }
            if (needed.isEmpty() || needed.any { it.isSupported(true) }) return
            val isProtected = needed.any { group ->
                (0 until group.length).any { group.getTrackSupport(it) == C.FORMAT_UNSUPPORTED_DRM }
            }
            onFailed(if (isProtected) PlaybackFailure.PROTECTED else PlaybackFailure.UNSUPPORTED)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) return
            queue.onPlaying()
            if (!isMarked) WatchLog(this@PlayerActivity).add(intent.getStringArrayListExtra(WATCHED).orEmpty())
            isMarked = true
        }
    }

    companion object {
        private const val TITLE = "title"
        private const val WATCHED = "watched"
        private const val STREAMS = "streams"
        private const val URL = "url"
        private const val TYPE = "type"
        private const val HEADERS = "headers"
        private const val COOKIES = "cookies"
        private const val POSITION = "position"
        private const val PLAY_WHEN_READY = "play_when_ready"
        private const val CURRENT = "current"
        private const val FAILURE = "failure"
        private const val MAX_TITLE = 200

        /**
         * [streams] in the order to try them, at most [StreamQueue.MAX_STREAMS] of them. [watched] is what to
         * add to the watch history once one plays.
         */
        fun intent(
            context: Context, title: String, streams: List<DetectedStream>, watched: List<String>,
            cookiesFor: (String) -> String?,
        ): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(TITLE, title.take(MAX_TITLE))
                .putStringArrayListExtra(WATCHED, ArrayList(watched))
                .putParcelableArrayListExtra(STREAMS, streams.mapTo(ArrayList()) { bundleOf(it, cookiesFor(it.url)) })

        private fun bundleOf(stream: DetectedStream, cookies: String?) = Bundle().apply {
            putString(COOKIES, cookies)
            putString(URL, stream.url)
            putString(TYPE, stream.type.name)
            putBundle(HEADERS, Bundle().apply {
                stream.headers.forEach { (name, value) -> putString(name, value) }
            })
        }

        private fun streamOf(bundle: Bundle): DetectedStream {
            val headers = bundle.getBundle(HEADERS) ?: Bundle.EMPTY
            return DetectedStream(
                url = bundle.getString(URL).orEmpty(),
                type = StreamType.valueOf(bundle.getString(TYPE).orEmpty()),
                headers = headers.keySet().associateWith { headers.getString(it).orEmpty() },
            )
        }
    }
}
