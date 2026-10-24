package io.github.p2kkx.braviascreensaver

import java.io.IOException
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element

data class DavEntry(val path: String, val isDirectory: Boolean, val mimeType: String?)

private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8" ?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:resourcetype/>
    <d:getcontenttype/>
  </d:prop>
</d:propfind>"""

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp")

/** Minimal WebDAV client (same approach as Galgal's core-webdav: plain OkHttp, app password via basic auth). */
class NextcloudClient(private val config: Config) {
    private val http = OkHttpClient()
    private val auth = Credentials.basic(config.user, config.appPassword)
    private val davBase = "${config.serverUrl}/remote.php/dav/files/${encodeSegment(config.user)}"

    /** Remote paths (relative to the user's root) of all images in the configured folder. */
    suspend fun listImages(): List<String> = withContext(Dispatchers.IO) {
        val result = mutableListOf<String>()
        val pending = ArrayDeque(listOf(config.folder))
        while (pending.isNotEmpty()) {
            val folder = pending.removeFirst()
            for (entry in listFolder(folder)) {
                when {
                    entry.isDirectory -> if (config.recursive) pending += entry.path
                    isImage(entry) -> result += entry.path
                }
            }
        }
        result
    }

    private fun listFolder(folder: String): List<DavEntry> {
        val request = Request.Builder()
            .url("$davBase/${encodePath(folder)}/")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody("application/xml".toMediaType()))
            .header("Depth", "1")
            .header("Authorization", auth)
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Ordner '$folder' nicht lesbar: HTTP ${response.code}")
            val davPrefix = URL(config.serverUrl).path.trimEnd('/') + "/remote.php/dav/files/${config.user}"
            return parseMultiStatus(response.body!!.string(), davPrefix)
                .filterNot { it.path == folder.trim('/') }
        }
    }

    /**
     * Server-scaled preview (EXIF rotation already applied) fitting [width]x[height] – a few hundred
     * KB instead of a multi-MB original. `null` if the server has no preview for this file.
     */
    suspend fun downloadPreview(path: String, width: Int, height: Int): ByteArray? = withContext(Dispatchers.IO) {
        val url = "${config.serverUrl}/index.php/core/preview.png".toHttpUrl().newBuilder()
            .addQueryParameter("file", "/$path")
            .addQueryParameter("x", width.toString())
            .addQueryParameter("y", height.toString())
            .addQueryParameter("a", "1")
            .build()
        download(Request.Builder().url(url).header("Authorization", auth).build(), path)
    }

    suspend fun downloadOriginal(path: String): ByteArray? = withContext(Dispatchers.IO) {
        download(Request.Builder().url("$davBase/${encodePath(path)}").header("Authorization", auth).build(), path)
    }

    private fun download(request: Request, path: String): ByteArray? =
        http.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (!response.isSuccessful) throw IOException("Download '$path' fehlgeschlagen: HTTP ${response.code}")
            response.body!!.bytes()
        }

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
