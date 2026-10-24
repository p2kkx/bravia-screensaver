package io.github.p2kkx.braviascreensaver

import java.util.Properties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsingTest {
    @Test
    fun `multistatus yields decoded relative paths`() {
        val xml = """<?xml version="1.0"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response><d:href>/nc/public.php/dav/files/AbC123/Photos/TV/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
              <d:response><d:href>/nc/public.php/dav/files/AbC123/Photos/TV/Urlaub%202024+1.jpg</d:href>
                <d:propstat><d:prop><d:resourcetype/><d:getcontenttype>image/jpeg</d:getcontenttype></d:prop></d:propstat></d:response>
              <d:response><d:href>/nc/public.php/dav/files/AbC123/Photos/TV/Sub/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:getcontenttype/></d:prop></d:propstat></d:response>
            </d:multistatus>"""

        val entries = parseMultiStatus(xml, "/nc/public.php/dav/files/AbC123")

        assertEquals(listOf("Photos/TV", "Photos/TV/Urlaub 2024+1.jpg", "Photos/TV/Sub"), entries.map { it.path })
        assertEquals("image/jpeg", entries[1].mimeType)
        assertFalse(entries[1].isDirectory)
        assertTrue(entries[2].isDirectory)
        assertEquals(null, entries[2].mimeType)
    }

    @Test
    fun `config splits share link and applies defaults`() {
        val config = Config.parse(Properties().apply {
            setProperty("shareUrl", "https://cloud.example.com/nextcloud/index.php/s/AbC123/")
            setProperty("sharePassword", "secret")
            setProperty("folder", "/Photos/TV/")
            setProperty("scaleMode", "scrollFill")
        })
        assertEquals(listOf(Share("https://cloud.example.com/nextcloud", "AbC123", "secret", "Photos/TV")), config.shares)
        assertEquals(20L, config.intervalSeconds)
        assertEquals(Shuffle.FOLDER, config.shuffle)
        assertEquals(ScaleMode.SCROLL_FILL, config.scaleMode)
    }

    @Test
    fun `numbered shares are read in numeric order`() {
        val config = Config.parse(Properties().apply {
            setProperty("shareUrl.10", "https://b.example.com/s/Ten")
            setProperty("shareUrl.2", "https://a.example.com/s/Two")
            setProperty("folder.2", "Urlaub")
            setProperty("shareUrl", "https://a.example.com/s/Base")
            setProperty("shuffle", "true")
        })
        assertEquals(Shuffle.ALL, config.shuffle)
        assertEquals(listOf("Base", "Two", "Ten"), config.shares.map { it.token })
        assertEquals("Urlaub", config.shares[1].folder)
        assertEquals("", config.shares[2].password)
        assertEquals(ScaleMode.ZOOM_SCROLL_FILL, config.scaleMode)
        assertEquals(0.25, config.zoomTimeRatio, 0.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non-share url is rejected`() {
        Config.parse(Properties().apply { setProperty("shareUrl", "https://cloud.example.com/apps/files") })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `config without any share is rejected`() {
        Config.parse(Properties().apply { setProperty("intervalSeconds", "10") })
    }
}
