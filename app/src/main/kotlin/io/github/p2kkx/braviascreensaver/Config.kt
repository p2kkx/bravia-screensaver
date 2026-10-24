package io.github.p2kkx.braviascreensaver

import android.content.Context
import java.util.Properties

const val CONFIG_FILE_NAME = "screensaver.properties"

/** `https://host[/sub]/s/<token>`, also the `index.php/s/` variant. */
private val SHARE_LINK = Regex("""(https?://.+?)(?:/index\.php)?/s/([A-Za-z0-9]+)""")
private val SHARE_URL_KEY = Regex("""shareUrl(\.\d+)?""")

/** One public share link (optionally narrowed to a subfolder) to take images from. */
data class Share(
    /** Nextcloud base URL, derived from the share link (keeps a sub-path like `/nextcloud`). */
    val serverUrl: String,
    /** The share token, i.e. the part after `/s/` in the link. */
    val token: String,
    /** Empty if the share has no password. */
    val password: String = "",
    /** Optional subfolder inside the share, empty = share root. */
    val folder: String = "",
)

enum class ScaleMode {
    /** Whole image visible, black bars. */
    FIT,
    /** Fills the screen, overflow cropped. */
    FILL,
    /** Fills the screen and pans slowly over the overflow during the interval, so everything is seen once. */
    SCROLL_FILL,
    /** Shows the whole image first (see [Config.zoomTimeRatio]), then zooms into one edge and pans like [SCROLL_FILL]. */
    ZOOM_SCROLL_FILL,
}

enum class Shuffle {
    /** Shares in config order, each sorted by name. */
    OFF,
    /** All images of all shares mixed. */
    ALL,
    /** Shares in random order, each one's images shuffled and shown in full before the next share. */
    FOLDER,
}

data class Config(
    val shares: List<Share>,
    val intervalSeconds: Long = 20,
    val recursive: Boolean = false,
    val shuffle: Shuffle = Shuffle.FOLDER,
    val scaleMode: ScaleMode = ScaleMode.ZOOM_SCROLL_FILL,
    /** Share of the interval the whole image is shown before zooming in ([ScaleMode.ZOOM_SCROLL_FILL]). */
    val zoomTimeRatio: Double = 0.25,
) {
    companion object {
        /**
         * Shares are `shareUrl` / `sharePassword` / `folder`, plus any number of numbered ones
         * (`shareUrl.2`, `sharePassword.2`, `folder.2`, …) – the same link may appear several
         * times with different folders.
         */
        fun parse(props: Properties): Config {
            fun optional(key: String) = props.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }

            val suffixes = props.stringPropertyNames()
                .mapNotNull { key -> SHARE_URL_KEY.matchEntire(key)?.groupValues?.get(1) }
                .sortedBy { it.removePrefix(".").toIntOrNull() ?: 0 }
            val shares = suffixes.mapNotNull { suffix ->
                val url = optional("shareUrl$suffix")?.trimEnd('/') ?: return@mapNotNull null
                val match = SHARE_LINK.matchEntire(url)
                    ?: throw IllegalArgumentException("'shareUrl$suffix' ist kein Freigabelink (erwartet https://…/s/<token>)")
                Share(
                    serverUrl = match.groupValues[1],
                    token = match.groupValues[2],
                    password = optional("sharePassword$suffix") ?: "",
                    folder = optional("folder$suffix")?.trim('/') ?: "",
                )
            }
            if (shares.isEmpty()) throw IllegalArgumentException("Kein 'shareUrl' in $CONFIG_FILE_NAME")

            return Config(
                shares = shares,
                intervalSeconds = optional("intervalSeconds")?.toLongOrNull()?.coerceAtLeast(3) ?: 20,
                recursive = optional("recursive")?.toBoolean() ?: false,
                shuffle = when (optional("shuffle")?.lowercase()) {
                    "true" -> Shuffle.ALL
                    "false" -> Shuffle.OFF
                    else -> Shuffle.FOLDER
                },
                scaleMode = when (optional("scaleMode")?.lowercase()) {
                    "fill" -> ScaleMode.FILL
                    "fit" -> ScaleMode.FIT
                    "scrollfill" -> ScaleMode.SCROLL_FILL
                    else -> ScaleMode.ZOOM_SCROLL_FILL
                },
                zoomTimeRatio = optional("zoomTimeRatio")?.toDoubleOrNull()?.coerceIn(0.0, 0.8) ?: 0.25,
            )
        }

        /**
         * A file pushed via adb into the app's external files dir wins over the one baked into
         * the APK, so folder/interval can be changed without rebuilding.
         */
        fun load(context: Context): Config {
            val props = Properties()
            val override = context.getExternalFilesDir(null)?.resolve(CONFIG_FILE_NAME)
            if (override?.isFile == true) {
                override.reader().use(props::load)
            } else {
                runCatching { context.assets.open(CONFIG_FILE_NAME) }
                    .getOrElse { throw IllegalStateException("Keine $CONFIG_FILE_NAME gefunden (weder im APK noch per adb abgelegt)") }
                    .reader().use(props::load)
            }
            return parse(props)
        }
    }
}
