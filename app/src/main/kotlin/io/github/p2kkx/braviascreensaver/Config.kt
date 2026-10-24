package io.github.p2kkx.braviascreensaver

import android.content.Context
import java.util.Properties

const val CONFIG_FILE_NAME = "screensaver.properties"

data class Config(
    val serverUrl: String,
    val user: String,
    val appPassword: String,
    val folder: String,
    val intervalSeconds: Long = 20,
    val recursive: Boolean = false,
    val shuffle: Boolean = true,
    /** `fit` shows the whole image (black bars), `fill` crops to fill the screen. */
    val fill: Boolean = false,
) {
    companion object {
        fun parse(props: Properties): Config {
            fun required(key: String) = props.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("'$key' fehlt in $CONFIG_FILE_NAME")
            fun optional(key: String) = props.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }

            return Config(
                serverUrl = required("serverUrl").trimEnd('/'),
                user = required("user"),
                appPassword = required("appPassword"),
                folder = required("folder").trim('/'),
                intervalSeconds = optional("intervalSeconds")?.toLongOrNull()?.coerceAtLeast(3) ?: 20,
                recursive = optional("recursive")?.toBoolean() ?: false,
                shuffle = optional("shuffle")?.toBoolean() ?: true,
                fill = optional("scaleMode")?.equals("fill", ignoreCase = true) ?: false,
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
