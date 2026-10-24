package io.github.p2kkx.braviascreensaver

import android.content.Context
import android.view.Gravity
import android.view.TextureView
import android.widget.FrameLayout
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val PREPARE_TIMEOUT_MS = 30_000L

/**
 * One video at a time, streamed progressively from the share (no full download first). A
 * TextureView instead of a SurfaceView, so it can be crossfaded like the images.
 */
class VideoLayer(private val context: Context) {
    val view = TextureView(context).apply {
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        alpha = 0f
    }
    private var player: ExoPlayer? = null

    /** Loads the video up to the first frame; its length in ms, or `null` if it can't be played. */
    suspend fun prepare(url: String, authHeader: String, sound: Boolean): Long? {
        release()
        val dataSource = DefaultHttpDataSource.Factory().setDefaultRequestProperties(mapOf("Authorization" to authHeader))
        val player = ExoPlayer.Builder(context).build().also { player = it }
        player.setVideoTextureView(view)
        player.volume = if (sound) 1f else 0f
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) = fit(videoSize)
        })
        player.setMediaSource(ProgressiveMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(url)))
        player.prepare()
        val ready = withTimeoutOrNull(PREPARE_TIMEOUT_MS) { awaitState(Player.STATE_READY) } ?: false
        return player.duration.takeIf { ready && it != C.TIME_UNSET }
    }

    /** Plays the prepared video to the end (or until it fails). */
    suspend fun playToEnd() {
        player?.play()
        awaitState(Player.STATE_ENDED)
    }

    fun release() {
        player?.release()
        player = null
    }

    /** `true` once [state] is reached, `false` on a playback error. */
    private suspend fun awaitState(state: Int): Boolean {
        val player = player ?: return false
        if (player.playbackState == state) return true
        return suspendCancellableCoroutine { cont ->
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == state) done(true)
                }

                override fun onPlayerError(error: PlaybackException) = done(false)

                fun done(result: Boolean) {
                    player.removeListener(this)
                    if (cont.isActive) cont.resume(result)
                }
            }
            player.addListener(listener)
            cont.invokeOnCancellation { player.removeListener(listener) }
        }
    }

    /** Whole video visible, centred with black bars. */
    private fun fit(size: VideoSize) {
        val parent = view.parent as? FrameLayout ?: return
        if (size.width == 0 || size.height == 0 || parent.width == 0) return
        val videoRatio = size.width * size.pixelWidthHeightRatio / size.height
        val parentRatio = parent.width.toFloat() / parent.height
        val (w, h) = if (videoRatio > parentRatio) {
            parent.width to (parent.width / videoRatio).toInt()
        } else {
            (parent.height * videoRatio).toInt() to parent.height
        }
        view.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
    }
}
