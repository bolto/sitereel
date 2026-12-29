package com.webstream.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.webstream.shared.DetectedStream

/** Plays one detected stream fullscreen. */
@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private lateinit var view: PlayerView
    private var player: ExoPlayer? = null
    private var position = C.TIME_UNSET
    private var playWhenReady = true

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        view = findViewById(R.id.player)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.hideSystemBars()
        savedInstanceState?.let {
            position = it.getLong(POSITION, C.TIME_UNSET)
            playWhenReady = it.getBoolean(PLAY_WHEN_READY, true)
        }
    }

    override fun onStart() {
        super.onStart()
        startPlayer()
    }

    override fun onStop() {
        stopPlayer()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        rememberPosition()
        outState.putLong(POSITION, position)
        outState.putBoolean(PLAY_WHEN_READY, playWhenReady)
        super.onSaveInstanceState(outState)
    }

    private fun startPlayer() {
        val item = MediaItem.Builder()
            .setUri(intent.getStringExtra(URL))
            .setMimeType(intent.getStringExtra(MIME_TYPE))
            .build()
        val audio = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory()))
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also {
                view.player = it
                it.addListener(ErrorListener())
                it.setMediaItem(item, position)
                it.playWhenReady = playWhenReady
                it.prepare()
            }
    }

    /** Sends the page's headers, plus the site's cookies to the stream's own host only. */
    private fun dataSourceFactory(): ResolvingDataSource.Factory {
        val headers = intent.getBundleExtra(HEADERS)?.let { bundle ->
            bundle.keySet().associateWith { bundle.getString(it).orEmpty() }
        }.orEmpty()
        val cookies = intent.getStringExtra(COOKIES)
        val host = Uri.parse(intent.getStringExtra(URL)).host
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
        return ResolvingDataSource.Factory(http) { spec ->
            if (cookies == null || spec.uri.host != host) spec else spec.withAdditionalHeaders(mapOf("Cookie" to cookies))
        }
    }

    private fun rememberPosition() {
        player?.let {
            // A live stream should resume at its live edge, not at an old position.
            position = if (it.isCurrentMediaItemLive) C.TIME_UNSET else it.currentPosition
            playWhenReady = it.playWhenReady
        }
    }

    private fun stopPlayer() {
        rememberPosition()
        view.player = null
        player?.release()
        player = null
    }

    private inner class ErrorListener : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            val text = getString(R.string.playback_failed, error.errorCodeName)
            Toast.makeText(this@PlayerActivity, text, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val URL = "url"
        private const val MIME_TYPE = "mime_type"
        private const val HEADERS = "headers"
        private const val COOKIES = "cookies"
        private const val POSITION = "position"
        private const val PLAY_WHEN_READY = "play_when_ready"

        fun intent(context: Context, stream: DetectedStream, cookies: String?): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(URL, stream.url)
                .putExtra(MIME_TYPE, stream.type.mimeType)
                .putExtra(COOKIES, cookies)
                .putExtra(HEADERS, Bundle().apply {
                    stream.headers.forEach { (name, value) -> putString(name, value) }
                })
    }
}
