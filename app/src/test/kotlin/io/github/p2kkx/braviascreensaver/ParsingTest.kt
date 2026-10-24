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
              <d:response><d:href>/nc/remote.php/dav/files/alex/Photos/TV/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
              <d:response><d:href>/nc/remote.php/dav/files/alex/Photos/TV/Urlaub%202024+1.jpg</d:href>
                <d:propstat><d:prop><d:resourcetype/><d:getcontenttype>image/jpeg</d:getcontenttype></d:prop></d:propstat></d:response>
              <d:response><d:href>/nc/remote.php/dav/files/alex/Photos/TV/Sub/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:getcontenttype/></d:prop></d:propstat></d:response>
            </d:multistatus>"""

        val entries = parseMultiStatus(xml, "/nc/remote.php/dav/files/alex")

        assertEquals(listOf("Photos/TV", "Photos/TV/Urlaub 2024+1.jpg", "Photos/TV/Sub"), entries.map { it.path })
        assertEquals("image/jpeg", entries[1].mimeType)
        assertFalse(entries[1].isDirectory)
        assertTrue(entries[2].isDirectory)
        assertEquals(null, entries[2].mimeType)
    }

    @Test
    fun `config applies defaults and normalizes`() {
        val config = Config.parse(Properties().apply {
            setProperty("serverUrl", "https://cloud.example.com/")
            setProperty("user", "alex")
            setProperty("appPassword", "secret")
            setProperty("folder", "/Photos/TV/")
            setProperty("scaleMode", "fill")
        })
        assertEquals("https://cloud.example.com", config.serverUrl)
        assertEquals("Photos/TV", config.folder)
        assertEquals(20L, config.intervalSeconds)
        assertTrue(config.shuffle)
        assertTrue(config.fill)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `config without password is rejected`() {
        Config.parse(Properties().apply {
            setProperty("serverUrl", "https://x")
            setProperty("user", "alex")
            setProperty("folder", "TV")
        })
    }
}
