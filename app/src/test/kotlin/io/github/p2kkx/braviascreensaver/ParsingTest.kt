package io.github.p2kkx.braviascreensaver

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
        val config = Config.parse(
            """
            shares:
              - url: https://cloud.example.com/nextcloud/index.php/s/AbC123/
                password: "0123"
                folder: /Photos/TV/
            scaleMode: scrollFill
            """.trimIndent(),
        )
        assertEquals(listOf(Share("https://cloud.example.com/nextcloud", "AbC123", "0123", "Photos/TV")), config.shares)
        assertEquals(20L, config.intervalSeconds)
        assertEquals(Shuffle.FOLDER, config.shuffle)
        assertEquals(ScaleMode.SCROLL_FILL, config.scaleMode)
    }

    @Test
    fun `list of shares, folders expand to entries, yaml booleans`() {
        val config = Config.parse(
            """
            shares:
              - url: https://a.example.com/s/One
                folders: [Urlaub, Wandern]
              - url: https://b.example.com/s/Two
            intervalSeconds: 30
            shuffle: true
            recursive: true
            playVideos: true
            minVideoSeconds: 5
            maxVideoSeconds: 90
            """.trimIndent(),
        )
        assertEquals(listOf("One/Urlaub", "One/Wandern", "Two/"), config.shares.map { "${it.token}/${it.folder}" })
        assertEquals("", config.shares[2].password)
        assertEquals(30L, config.intervalSeconds)
        assertEquals(Shuffle.ALL, config.shuffle)
        assertTrue(config.recursive)
        assertEquals(ScaleMode.ZOOM_SCROLL_FILL, config.scaleMode)
        assertEquals(0.25, config.zoomTimeRatio, 0.0)
        assertTrue(config.playVideos)
        assertEquals(5L..90L, config.minVideoSeconds..config.maxVideoSeconds)
        assertFalse(config.videoSound)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non-share url is rejected`() {
        Config.parse("shares:\n  - url: https://cloud.example.com/apps/files")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `config without any share is rejected`() {
        Config.parse("intervalSeconds: 10")
    }
}
