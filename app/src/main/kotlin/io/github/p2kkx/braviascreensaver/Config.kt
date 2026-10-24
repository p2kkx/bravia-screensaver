package io.github.p2kkx.braviascreensaver

import android.content.Context
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

const val CONFIG_FILE_NAME = "screensaver.yaml"

/** `https://host[/sub]/s/<token>`, also the `index.php/s/` variant. */
private val SHARE_LINK = Regex("""(https?://.+?)(?:/index\.php)?/s/([A-Za-z0-9]+)""")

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
    /** Videos are always played to the end, but only those whose length lies in [minVideoSeconds]..[maxVideoSeconds]. */
    val playVideos: Boolean = false,
    val minVideoSeconds: Long = 0,
    val maxVideoSeconds: Long = 60,
    val videoSound: Boolean = false,
) {
    companion object {
        /**
         * Parses the YAML config, e.g.
         * ```
         * shares:
         *   - url: https://cloud.example.com/s/AbC123
         *     password: "secret"
         *     folders: [Urlaub, Wandern]   # or `folder: Urlaub`, or none = whole share
         * intervalSeconds: 30
         * ```
         * Each folder of a share becomes its own [Share] entry (shuffle unit for [Shuffle.FOLDER]).
         */
        fun parse(yaml: String): Config {
            val root = Load(LoadSettings.builder().build()).loadFromString(yaml) as? Map<*, *>
                ?: throw IllegalArgumentException("$CONFIG_FILE_NAME ist leer oder kein YAML-Objekt")
            fun text(map: Map<*, *>, key: String) = map[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

            val entries = root["shares"] as? List<*>
                ?: throw IllegalArgumentException("'shares' fehlt in $CONFIG_FILE_NAME")
            val shares = entries.withIndex().flatMap { (i, entry) ->
                val map = entry as? Map<*, *> ?: throw IllegalArgumentException("shares[${i + 1}] ist kein Objekt mit 'url'")
                val url = text(map, "url")?.trimEnd('/') ?: throw IllegalArgumentException("shares[${i + 1}]: 'url' fehlt")
                val match = SHARE_LINK.matchEntire(url)
                    ?: throw IllegalArgumentException("shares[${i + 1}]: '$url' ist kein Freigabelink (erwartet https://…/s/<token>)")
                val folders = (map["folders"] as? List<*>)?.map { it.toString() }
                    ?: listOfNotNull(text(map, "folder")).ifEmpty { listOf("") }
                folders.map { folder ->
                    Share(
                        serverUrl = match.groupValues[1],
                        token = match.groupValues[2],
                        password = text(map, "password") ?: "",
                        folder = folder.trim().trim('/'),
                    )
                }
            }
            if (shares.isEmpty()) throw IllegalArgumentException("'shares' in $CONFIG_FILE_NAME ist leer")

            return Config(
                shares = shares,
                intervalSeconds = text(root, "intervalSeconds")?.toLongOrNull()?.coerceAtLeast(3) ?: 20,
                recursive = text(root, "recursive")?.toBoolean() ?: false,
                // YAML reads true/false as booleans, toString() brings them back to text.
                shuffle = when (text(root, "shuffle")?.lowercase()) {
                    "true" -> Shuffle.ALL
                    "false" -> Shuffle.OFF
                    else -> Shuffle.FOLDER
                },
                scaleMode = when (text(root, "scaleMode")?.lowercase()) {
                    "fill" -> ScaleMode.FILL
                    "fit" -> ScaleMode.FIT
                    "scrollfill" -> ScaleMode.SCROLL_FILL
                    else -> ScaleMode.ZOOM_SCROLL_FILL
                },
                zoomTimeRatio = text(root, "zoomTimeRatio")?.toDoubleOrNull()?.coerceIn(0.0, 0.8) ?: 0.25,
                playVideos = text(root, "playVideos")?.toBoolean() ?: false,
                minVideoSeconds = text(root, "minVideoSeconds")?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
                maxVideoSeconds = text(root, "maxVideoSeconds")?.toLongOrNull()?.coerceAtLeast(1) ?: 60,
                videoSound = text(root, "videoSound")?.toBoolean() ?: false,
            )
        }

        /**
         * A file pushed via adb into the app's external files dir wins over the one baked into
         * the APK, so shares/interval can be changed without rebuilding.
         */
        fun load(context: Context): Config {
            val override = context.getExternalFilesDir(null)?.resolve(CONFIG_FILE_NAME)
            val yaml = if (override?.isFile == true) {
                override.readText()
            } else {
                runCatching { context.assets.open(CONFIG_FILE_NAME) }
                    .getOrElse { throw IllegalStateException("Keine $CONFIG_FILE_NAME gefunden (weder im APK noch per adb abgelegt)") }
                    .reader().use { it.readText() }
            }
            return parse(yaml)
        }
    }
}
