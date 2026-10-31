package io.github.p2kkx.braviascreensaver

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

private const val TAG = "BraviaScreensaver"
private const val FADE_MS = 1500L
private const val ZOOM_MS = 2500L
private const val RETRY_MS = 60_000L
/** Share of images that pan top to bottom; the rest pan the other way. */
private const val TOP_TO_BOTTOM_SHARE = 0.93f

/** Full-screen crossfading slideshow of the configured Nextcloud shares; shared by the dream and the launcher activity. */
class Slideshow(private val context: Context) {
    private val front = imageView()
    private val back = imageView()
    private val message = TextView(context).apply {
        setTextColor(Color.LTGRAY)
        textSize = 22f
        gravity = Gravity.CENTER
        setPadding(64, 64, 64, 64)
    }
    private var current = front
    private var scaleMode = ScaleMode.ZOOM_SCROLL_FILL
    private var zoomTimeRatio = 0.25
    private var pan: ValueAnimator? = null
    private var scope: CoroutineScope? = null
    private val video = VideoLayer(context)
    /** Video lengths in seconds seen this session, so out-of-range videos aren't probed again each round. */
    private val videoSeconds = mutableMapOf<String, Long>()

    val view: View = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
        addView(video.view)
        addView(back)
        addView(front)
        addView(message)
    }

    fun start() {
        stop()
        scope = MainScope().apply { launch { run() } }
    }

    fun stop() {
        pan?.cancel()
        scope?.cancel()
        scope = null
        video.release()
    }

    private class Item(val client: NextcloudClient, val media: Media)

    private suspend fun CoroutineScope.run() {
        val config = try {
            withContext(Dispatchers.IO) { Config.load(context) }
        } catch (e: Exception) {
            showMessage(e.message ?: e.toString())
            return
        }
        scaleMode = config.scaleMode
        zoomTimeRatio = config.zoomTimeRatio
        val clients = config.shares.map { NextcloudClient(it, config.recursive) }
        val metrics = context.resources.displayMetrics
        val width = metrics.widthPixels.coerceAtLeast(1920)
        val height = metrics.heightPixels.coerceAtLeast(1080)
        val intervalMs = config.intervalSeconds * 1000

        // Re-list every round so new photos in the folders show up without restarting.
        while (isActive) {
            val errors = mutableListOf<String>()
            val groups = clients.map { client ->
                try {
                    client.listMedia(config.playVideos).map { Item(client, it) }
                } catch (e: Exception) {
                    Log.w(TAG, "Listing failed", e)
                    errors += e.message ?: e.toString()
                    emptyList()
                }
            }
            if (groups.all { it.isEmpty() }) {
                showMessage(if (errors.isEmpty()) "Keine Bilder in den Freigaben" else "Freigabe nicht erreichbar:\n${errors.joinToString("\n")}")
                delay(RETRY_MS)
                continue
            }
            val order = when (config.shuffle) {
                Shuffle.OFF -> groups.flatten()
                Shuffle.ALL -> groups.flatten().shuffled()
                Shuffle.FOLDER -> groups.shuffled().flatMap { it.shuffled() }
            }

            var next: Deferred<Bitmap?>? = null
            var shownAny = false
            for ((i, item) in order.withIndex()) {
                if (item.media.isVideo) {
                    if (playVideo(item, config)) shownAny = true
                    continue
                }
                val bitmap = (next ?: async { load(item, width, height) }).await()
                // Prefetch the following image while this one is on screen.
                next = order.getOrNull(i + 1)?.takeUnless { it.media.isVideo }?.let { p -> async { load(p, width, height) } }
                if (bitmap == null) continue
                show(bitmap, intervalMs)
                shownAny = true
                delay(intervalMs)
            }
            if (!shownAny) {
                showMessage("Bilder konnten nicht geladen werden")
                delay(RETRY_MS)
            }
        }
    }

    private suspend fun load(item: Item, width: Int, height: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                item.client.download(item.media.path)?.let { decode(it, width, height) }
            } catch (e: Exception) {
                Log.w(TAG, "Loading ${item.media.path} failed", e)
                null
            }
        }

    /**
     * Plays a video to the end if its length is within the configured range; `false` if it was
     * skipped. WebDAV doesn't report lengths, so the video is prepared (first frame buffered)
     * while the previous image stays on screen, and then measured.
     */
    private suspend fun playVideo(item: Item, config: Config): Boolean {
        val range = config.minVideoSeconds..config.maxVideoSeconds
        val path = item.media.path
        videoSeconds[path]?.let { if (it !in range) return false }
        val durationMs = video.prepare(item.client.streamUrl(path), item.client.authHeader, config.videoSound)
        if (durationMs == null) {
            Log.w(TAG, "Video $path not playable")
            return false
        }
        val seconds = durationMs / 1000
        videoSeconds[path] = seconds
        if (seconds !in range) {
            video.release()
            return false
        }
        message.visibility = View.GONE
        pan?.cancel()
        video.view.bringToFront()
        video.view.alpha = 0f
        video.view.animate().alpha(1f).setDuration(FADE_MS).start()
        video.playToEnd()
        // The last frame stays up until the next image has faded in over it.
        return true
    }

    /**
     * Public shares get no server-side previews without a browser session, so the original is
     * decoded here: downsampled to roughly screen size and turned upright per EXIF.
     */
    private fun decode(bytes: ByteArray, width: Int, height: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val rotation = runCatching { ExifInterface(bytes.inputStream()).rotationDegrees }.getOrDefault(0)
        val (w, h) = if (rotation % 180 == 0) bounds.outWidth to bounds.outHeight else bounds.outHeight to bounds.outWidth
        var sample = 1
        while (w / (sample * 2) >= width && h / (sample * 2) >= height) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        if (rotation == 0) return bitmap
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun show(bitmap: Bitmap, intervalMs: Long) {
        message.visibility = View.GONE
        val incoming = if (current === front) back else front
        val outgoing = current
        pan?.cancel()
        incoming.setImageBitmap(bitmap)
        when (scaleMode) {
            ScaleMode.FIT -> incoming.scaleType = ImageView.ScaleType.FIT_CENTER
            ScaleMode.FILL -> incoming.scaleType = ImageView.ScaleType.CENTER_CROP
            ScaleMode.SCROLL_FILL -> pan = startPan(incoming, bitmap, intervalMs, holdMs = FADE_MS, zoomMs = 0)
            ScaleMode.ZOOM_SCROLL_FILL -> pan = startPan(
                incoming, bitmap, intervalMs,
                holdMs = (intervalMs * zoomTimeRatio).toLong().coerceAtLeast(FADE_MS),
                zoomMs = ZOOM_MS,
            )
        }
        incoming.bringToFront()
        incoming.alpha = 0f
        incoming.animate().alpha(1f).setDuration(FADE_MS).withEndAction {
            outgoing.setImageDrawable(null)
            video.view.alpha = 0f
            video.release()
        }.start()
        current = incoming
    }

    /**
     * Animates the bitmap within the interval: [holdMs] standing still, then (if [zoomMs] > 0)
     * zooming from the fitted whole image into the covering scale at the start edge, then
     * sliding to the opposite edge, so the cropped-away part of a portrait/panorama is seen too.
     * Without zoom the hold already shows the covering start position.
     */
    private fun startPan(target: ImageView, bitmap: Bitmap, intervalMs: Long, holdMs: Long, zoomMs: Long): ValueAnimator {
        val metrics = context.resources.displayMetrics
        val viewW = (if (target.width > 0) target.width else metrics.widthPixels).toFloat()
        val viewH = (if (target.height > 0) target.height else metrics.heightPixels).toFloat()
        val fitScale = minOf(viewW / bitmap.width, viewH / bitmap.height)
        val fitX = (viewW - bitmap.width * fitScale) / 2
        val fitY = (viewH - bitmap.height * fitScale) / 2
        val fillScale = maxOf(viewW / bitmap.width, viewH / bitmap.height)
        val overflowX = bitmap.width * fillScale - viewW
        val overflowY = bitmap.height * fillScale - viewH
        // Pan ends before the next crossfade starts.
        val scrollMs = (intervalMs - holdMs - zoomMs - FADE_MS).coerceAtLeast(1)
        val ease = AccelerateDecelerateInterpolator()
        // 93 % of the images pan top to bottom (left to right), the rest the other way round.
        val reverse = Random.nextFloat() >= TOP_TO_BOTTOM_SHARE

        target.scaleType = ImageView.ScaleType.MATRIX
        val matrix = Matrix()
        fun apply(elapsedMs: Long) {
            val zoom = when {
                zoomMs == 0L -> 1f
                elapsedMs < holdMs -> 0f
                else -> ease.getInterpolation(((elapsedMs - holdMs).toFloat() / zoomMs).coerceAtMost(1f))
            }
            val scroll = ease.getInterpolation(((elapsedMs - holdMs - zoomMs).toFloat() / scrollMs).coerceIn(0f, 1f))
            val scale = fitScale + (fillScale - fitScale) * zoom
            matrix.setScale(scale, scale)
            // Reversed: the zoom ends at the far edge (offset grows with the zoom), then slides back.
            val offset = if (reverse) zoom * (1 - scroll) else scroll
            matrix.postTranslate(fitX * (1 - zoom) - overflowX * offset, fitY * (1 - zoom) - overflowY * offset)
            target.imageMatrix = matrix
        }
        apply(0)
        return ValueAnimator.ofInt(0, intervalMs.toInt()).apply {
            duration = intervalMs
            interpolator = LinearInterpolator()
            addUpdateListener { apply((it.animatedValue as Int).toLong()) }
            start()
        }
    }

    private fun showMessage(text: String) {
        message.text = text
        message.visibility = View.VISIBLE
        message.bringToFront()
    }

    private fun imageView() = ImageView(context).apply {
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
}
