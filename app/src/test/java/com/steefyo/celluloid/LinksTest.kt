package com.steefyo.celluloid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    @Test fun `finds the link inside shared text`() {
        assertEquals("https://x.com/a/status/1?s=20", Links.extract("Look at this https://x.com/a/status/1?s=20"))
        assertEquals("https://www.reddit.com/r/x/comments/1/t/", Links.extract("https://www.reddit.com/r/x/comments/1/t/."))
        assertEquals("https://v.redd.it/abc", Links.extract("(https://v.redd.it/abc)"))
        assertNull(Links.extract("no link here"))
        assertNull(Links.extract(null))
    }

    @Test fun `imgur gifv is really an mp4`() {
        assertEquals("https://i.imgur.com/abc.mp4", Links.extract("https://i.imgur.com/abc.gifv"))
    }

    @Test fun `hosts become corner labels`() {
        assertEquals("X.COM", Links.host("https://x.com/a/status/1"))
        assertEquals("REDDIT.COM", Links.host("https://www.reddit.com/r/x/"))
        assertEquals("REDDIT.COM", Links.host("https://old.reddit.com/r/x/"))
        assertEquals("LINK", Links.host("not a url"))
    }

    @Test fun `direct files need no extractor`() {
        assertTrue(Links.looksDirect("https://cdn.example.com/v/clip.mp4?x=1"))
        assertTrue(Links.looksDirect("https://media.tenor.com/a/b.gif"))
        assertFalse(Links.looksDirect("https://x.com/a/status/1"))
        assertFalse(Links.looksDirect("https://example.com/live/stream.m3u8"))
    }

    @Test fun `file names are safe and never empty`() {
        assertEquals("Cat  video.mp4".replace("  ", " "), Links.fileName("Cat: video?", "mp4"))
        assertTrue(Links.fileName("", "gif").endsWith(".gif"))
        assertTrue(Links.fileName("x".repeat(300), "mp4").length <= 85)
    }

    @Test fun `mime and extension round trip`() {
        assertEquals("image/gif", Links.mimeFor("gif"))
        assertEquals("gif", Links.extFor("image/gif"))
        assertEquals("mp4", Links.extFor("video/mp4; codecs=avc1"))
        assertEquals("video/mp4", Links.mimeFor(null))
    }

    @Test fun `finds media in a page`() {
        val html = """<html><head><meta property="og:title" content="A &amp; B"/><meta property="og:video" content="/v/clip.mp4"/></head></html>"""
        assertEquals("https://site.test/v/clip.mp4", Links.findInHtml(html, "https://site.test/post/1"))
        assertEquals("A & B", Links.pageTitle(html))
        val video = """<video controls><source src="https://cdn.test/a.webm" type="video/webm"></video>"""
        assertEquals("https://cdn.test/a.webm", Links.findInHtml(video, "https://site.test/"))
        assertNull(Links.findInHtml("<p>nothing</p>", "https://site.test/"))
    }

    @Test fun `titles from direct links read well`() {
        assertEquals("my clip final", Links.titleFromUrl("https://cdn.test/dir/my_clip-final.mp4"))
    }
}
