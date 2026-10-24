package io.github.p2kkx.braviascreensaver

import java.io.IOException
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element

data class Media(val path: String, val isVideo: Boolean)

data class DavEntry(val path: String, val isDirectory: Boolean, val mimeType: String?)

private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8" ?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:resourcetype/>
    <d:getcontenttype/>
  </d:prop>
</d:propfind>"""

private val VIDEO_EXTENSIONS = setOf("mp4", "mov", "m4v", "mkv", "webm", "3gp")
private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp")

/**
 * Read-only WebDAV access to a public share link (same approach as Galgal's core-webdav: plain
 * OkHttp). Nextcloud 29+ serves shares at `public.php/dav/files/<token>` with Basic auth
 * `anonymous:<password>`; older servers only know `public.php/webdav` with `<token>:<password>`,
 * used as fallback when the new endpoint answers 404.
 */
class NextcloudClient(private val share: Share, private val recursive: Boolean) {
    private val http = OkHttpClient()

    private class Endpoint(val base: String, val auth: String)

    private val modern = Endpoint(
        "${share.serverUrl}/public.php/dav/files/${share.token}",
        Credentials.basic("anonymous", share.password),
    )
    private val legacy = Endpoint(
        "${share.serverUrl}/public.php/webdav",
        Credentials.basic(share.token, share.password),
    )

    @Volatile private var endpoint = modern

    /** Images (and with [includeVideos] videos) in the configured folder, paths relative to the share root. */
    suspend fun listMedia(includeVideos: Boolean): List<Media> = withContext(Dispatchers.IO) {
        val result = mutableListOf<Media>()
        val pending = ArrayDeque(listOf(share.folder))
        while (pending.isNotEmpty()) {
            val folder = pending.removeFirst()
            for (entry in listFolder(folder)) {
                when {
                    // Hidden sync/system entries like `.drive_sync`.
                    entry.path.substringAfterLast('/').startsWith('.') -> Unit
                    entry.isDirectory -> if (recursive) pending += entry.path
                    isImage(entry) -> result += Media(entry.path, isVideo = false)
                    includeVideos && isVideo(entry) -> result += Media(entry.path, isVideo = true)
                }
            }
        }
        result.sortedBy { it.path }
    }

    private fun listFolder(folder: String): List<DavEntry> {
        val body = propfind(endpoint, folder) ?: if (endpoint === modern) {
            endpoint = legacy
            propfind(legacy, folder)
        } else {
            null
        } ?: throw IOException("'${share.token}/$folder' nicht gefunden (Freigabelink abgelaufen?)")
        val davPrefix = URL(endpoint.base).path
        return parseMultiStatus(body, davPrefix).filterNot { it.path == folder.trim('/') }
    }

    /** Multistatus body, or `null` on 404. */
    private fun propfind(endpoint: Endpoint, folder: String): String? {
        val request = Request.Builder()
            .url("${endpoint.base}/${encodePath(folder)}")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody("application/xml".toMediaType()))
            .header("Depth", "1")
            .header("Authorization", endpoint.auth)
            // Required by Nextcloud for non-GET requests on public.php/dav, otherwise 401.
            .header("X-Requested-With", "XMLHttpRequest")
            .build()
        http.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (response.code == 401) throw IOException("Passwort für Freigabe ${share.token} falsch")
            if (!response.isSuccessful) throw IOException("Ordner '$folder' nicht lesbar: HTTP ${response.code}")
            return response.body!!.string()
        }
    }

    /** The original file, `null` if it vanished meanwhile. */
    suspend fun download(path: String): ByteArray? = withContext(Dispatchers.IO) {
        val e = endpoint
        val request = Request.Builder().url("${e.base}/${encodePath(path)}").header("Authorization", e.auth).build()
        http.newCall(request).execute().use { response ->
            if (response.code == 404) return@withContext null
            if (!response.isSuccessful) throw IOException("Download '$path' fehlgeschlagen: HTTP ${response.code}")
            response.body!!.bytes()
        }
    }

    /** URL + auth header for streaming a video directly from the share, see [Media]. */
    fun streamUrl(path: String): String = "${endpoint.base}/${encodePath(path)}"

    val authHeader: String get() = endpoint.auth

    private fun isVideo(entry: DavEntry): Boolean =
        entry.mimeType?.startsWith("video/") == true ||
            entry.path.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS

    private fun isImage(entry: DavEntry): Boolean =
        entry.mimeType?.startsWith("image/") == true ||
            entry.path.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS

    private fun encodePath(path: String) = path.split('/').filter { it.isNotEmpty() }.joinToString("/", transform = ::encodeSegment)

    private fun encodeSegment(segment: String) = URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
}

/** Parses a PROPFIND multistatus; paths come back decoded and relative to [davPrefix]. */
internal fun parseMultiStatus(xml: String, davPrefix: String): List<DavEntry> {
    val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(xml.byteInputStream())
    val responses = doc.getElementsByTagNameNS("DAV:", "response")
    return (0 until responses.length).mapNotNull { i ->
        val response = responses.item(i) as Element
        val href = response.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim() ?: return@mapNotNull null
        // A literal '+' in a href is a plus, not a space.
        val decoded = URLDecoder.decode(href.replace("+", "%2B"), "UTF-8")
        DavEntry(
            path = decoded.substringAfter(davPrefix, decoded).trim('/'),
            isDirectory = response.getElementsByTagNameNS("DAV:", "collection").length > 0,
            mimeType = response.getElementsByTagNameNS("DAV:", "getcontenttype").item(0)?.textContent?.trim()?.ifEmpty { null },
        )
    }
}
