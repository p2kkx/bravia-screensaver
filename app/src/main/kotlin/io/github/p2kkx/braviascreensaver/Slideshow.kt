package io.github.p2kkx.braviascreensaver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.util.Log
import android.view.Gravity
import android.view.View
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

private const val TAG = "BraviaScreensaver"
private const val FADE_MS = 1500L
private const val RETRY_MS = 60_000L

/** Full-screen crossfading slideshow of one Nextcloud folder; shared by the dream and the launcher activity. */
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
    private var scope: CoroutineScope? = null

    val view: View = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
        addView(back)
        addView(front)
        addView(message)
    }

    fun start() {
        stop()
        scope = MainScope().apply { launch { run() } }
    }

    fun stop() {
        scope?.cancel()
        scope = null
    }

    private suspend fun CoroutineScope.run() {
        val config = try {
            withContext(Dispatchers.IO) { Config.load(context) }
        } catch (e: Exception) {
            showMessage(e.message ?: e.toString())
            return
        }
        listOf(front, back).forEach {
            it.scaleType = if (config.fill) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        }
        val client = NextcloudClient(config)
        val metrics = context.resources.displayMetrics
        val width = metrics.widthPixels.coerceAtLeast(1920)
        val height = metrics.heightPixels.coerceAtLeast(1080)

        // Re-list every round so new photos in the folder show up without restarting.
        while (isActive) {
            val paths = try {
                client.listImages()
            } catch (e: Exception) {
                Log.w(TAG, "Listing failed", e)
                showMessage("Freigabe nicht erreichbar:\n${e.message}")
                delay(RETRY_MS)
                continue
            }
            if (paths.isEmpty()) {
                showMessage("Keine Bilder in der Freigabe${if (config.folder.isEmpty()) "" else " ('${config.folder}')"}")
                delay(RETRY_MS)
                continue
            }
            val order = if (config.shuffle) paths.shuffled() else paths.sorted()

            var next: Deferred<Bitmap?>? = null
            var shownAny = false
            for ((i, path) in order.withIndex()) {
                val bitmap = (next ?: async { load(client, path, width, height) }).await()
                // Prefetch the following image while this one is on screen.
                next = order.getOrNull(i + 1)?.let { p -> async { load(client, p, width, height) } }
                if (bitmap == null) continue
                show(bitmap)
                shownAny = true
                delay(config.intervalSeconds * 1000)
            }
            if (!shownAny) {
                showMessage("Bilder konnten nicht geladen werden")
                delay(RETRY_MS)
            }
        }
    }

    private suspend fun load(client: NextcloudClient, path: String, width: Int, height: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                client.download(path)?.let { decode(it, width, height) }
            } catch (e: Exception) {
                Log.w(TAG, "Loading $path failed", e)
                null
            }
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

    private fun show(bitmap: Bitmap) {
        message.visibility = View.GONE
        val incoming = if (current === front) back else front
        val outgoing = current
        incoming.setImageBitmap(bitmap)
        incoming.bringToFront()
        incoming.alpha = 0f
        incoming.animate().alpha(1f).setDuration(FADE_MS).withEndAction { outgoing.setImageDrawable(null) }.start()
        current = incoming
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
