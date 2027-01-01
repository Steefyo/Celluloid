package com.steefyo.celluloid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SitesTest {
    @Test fun `recognises X and Reddit links`() {
        assertEquals("2133862898736812189", Sites.tweetId("https://x.com/Eunnieposh/status/2133862898736812189?s=20"))
        assertEquals("123", Sites.tweetId("https://twitter.com/i/web/status/123"))
        assertNull(Sites.tweetId("https://x.com/Eunnieposh"))
        assertEquals("1cl9h0u", Sites.redditId("https://www.reddit.com/r/Unexpected/comments/1cl9h0u/the_insurance_claim/"))
        assertEquals("1cl9h0u", Sites.redditId("https://redd.it/1cl9h0u"))
        assertEquals("124pp33", Sites.redditId("https://www.reddit.com/comments/124pp33"))
        assertTrue(Sites.isRedditShare("https://www.reddit.com/r/videos/s/AbCdEf123"))
        assertEquals("abc123", Sites.vredditId("https://v.redd.it/abc123/DASH_720.mp4?source=fallback"))
        assertEquals("https://v.redd.it/abc123/DASHPlaylist.mpd", Sites.vredditMpd("abc123"))
    }

    // Shortened from a real fxtwitter answer for a GIF post.
    private val gifTweet = """{"code":200,"tweet":{"id":"1","text":"This has to be one of the funniest GIFs https://t.co/abc","author":{"name":"Njay","screen_name":"Eunnieposh"},
        "media":{"all":[{"type":"gif","url":"https://video.twimg.com/tweet_video/HZ0.mp4","width":320,"height":568,"duration":0,
        "variants":[{"url":"https://video.twimg.com/tweet_video/HZ0.mp4","bitrate":0,"content_type":"video/mp4"}]}]}}}"""

    private val videoTweet = """{"code":200,"tweet":{"id":"2","text":"clip","author":{"name":"ath"},"media":{"all":[{"type":"video","url":"https://video.twimg.com/a/vid/avc1/1054x720/x.mp4","width":1054,"height":720,"duration":16,
        "variants":[{"url":"https://video.twimg.com/a/pl/x.m3u8","bitrate":0,"content_type":"application/x-mpegURL"},
        {"url":"https://video.twimg.com/a/vid/avc1/394x270/a.mp4","bitrate":256000,"content_type":"video/mp4"},
        {"url":"https://video.twimg.com/a/vid/avc1/526x360/b.mp4","bitrate":832000,"content_type":"video/mp4"},
        {"url":"https://video.twimg.com/a/vid/avc1/1054x720/c.mp4","bitrate":2176000,"content_type":"video/mp4"}]}]}}}"""

    @Test fun `an X GIF is a gif, with the t·co link taken out of the title`() {
        val r = Sites.parseTweet(gifTweet, 0) as Resolved.Found
        assertEquals(1, r.media.size)
        assertTrue(r.media[0].gif)
        assertEquals("https://video.twimg.com/tweet_video/HZ0.mp4", r.media[0].url)
        assertEquals("Njay · This has to be one of the funniest GIFs", r.media[0].title)
    }

    @Test fun `an X video picks the best mp4 under the size cap`() {
        val best = Sites.parseTweet(videoTweet, 0) as Resolved.Found
        assertEquals("https://video.twimg.com/a/vid/avc1/1054x720/c.mp4", best.media[0].url)
        assertEquals(16, best.media[0].duration)
        val small = Sites.parseTweet(videoTweet, 480) as Resolved.Found
        assertEquals("https://video.twimg.com/a/vid/avc1/526x360/b.mp4", small.media[0].url)
    }

    @Test fun `a gone tweet is reported`() {
        try {
            Sites.parseTweet("""{"code":404,"tweet":{"type":"tombstone","message":"This post is unavailable"}}""", 0)
            throw AssertionError("expected a Failure")
        } catch (e: Failure) { assertEquals("This post is unavailable", e.message) }
    }

    @Test fun `a Reddit video post leads to its DASH manifest`() {
        val json = """[{"data":{"children":[{"data":{"title":"Wait for it","subreddit":"MadeMeSmile","is_video":true,
            "secure_media":{"reddit_video":{"fallback_url":"https://v.redd.it/zv89llsvexdz/DASH_720.mp4?source=fallback","duration":12,"has_audio":true}}}}]}}]"""
        assertEquals(Resolved.Follow("https://v.redd.it/zv89llsvexdz/DASHPlaylist.mpd"), Sites.parseRedditPost(json, 0))
    }

    @Test fun `a Reddit gif post and a gallery are gifs`() {
        val gif = """[{"data":{"children":[{"data":{"title":"cat","subreddit":"gifs","url":"https://i.redd.it/abc.gif","preview":{"reddit_video_preview":{"fallback_url":"https://v.redd.it/x/DASH_480.mp4"}}}}]}}]"""
        val g = Sites.parseRedditPost(gif, 0) as Resolved.Found
        assertEquals("https://i.redd.it/abc.gif", g.media[0].url); assertTrue(g.media[0].gif)
        val gallery = """[{"data":{"children":[{"data":{"title":"two","subreddit":"gifs","is_gallery":true,
            "gallery_data":{"items":[{"media_id":"b"},{"media_id":"a"}]},
            "media_metadata":{"a":{"e":"AnimatedImage","s":{"gif":"https://i.redd.it/a.gif","mp4":"https://i.redd.it/a.mp4"}},"b":{"e":"AnimatedImage","s":{"gif":"https://i.redd.it/b.gif"}}}}}]}}]"""
        val r = Sites.parseRedditPost(gallery, 0) as Resolved.Found
        assertEquals(listOf("https://i.redd.it/b.gif", "https://i.redd.it/a.gif"), r.media.map { it.url })
        assertEquals("two · r/gifs (1)", r.media[0].title)
    }

    @Test fun `a Reddit link post is followed and a crosspost is unwrapped`() {
        val link = """[{"data":{"children":[{"data":{"title":"t","url":"https://www.youtube.com/watch?v=x"}}]}}]"""
        assertEquals(Resolved.Follow("https://www.youtube.com/watch?v=x"), Sites.parseRedditPost(link, 0))
        val cross = """[{"data":{"children":[{"data":{"title":"outer","crosspost_parent_list":[{"title":"inner","subreddit":"r","url":"https://i.redd.it/z.gif"}]}}]}}]"""
        val r = Sites.parseRedditPost(cross, 0) as Resolved.Found
        assertEquals("inner · r/r", r.media[0].title)
    }

    @Test fun `a DASH manifest gives the best video and its audio`() {
        val mpd = """<MPD><Period>
            <AdaptationSet contentType="video"><Representation bandwidth="500000" height="360" mimeType="video/mp4"><BaseURL>DASH_360.mp4</BaseURL></Representation>
            <Representation bandwidth="2000000" height="720" mimeType="video/mp4"><BaseURL>DASH_720.mp4</BaseURL></Representation>
            <Representation bandwidth="4000000" height="1080" mimeType="video/mp4"><BaseURL>DASH_1080.mp4</BaseURL></Representation></AdaptationSet>
            <AdaptationSet contentType="audio"><Representation bandwidth="128000" mimeType="audio/mp4"><BaseURL>DASH_AUDIO_128.mp4</BaseURL></Representation>
            <Representation bandwidth="64000" mimeType="audio/mp4"><BaseURL>DASH_AUDIO_64.mp4</BaseURL></Representation></AdaptationSet></Period></MPD>"""
        val best = Sites.parseMpd(mpd, "https://v.redd.it/abc", 0, "t") as Resolved.Found
        assertEquals("https://v.redd.it/abc/DASH_1080.mp4", best.media[0].url)
        assertEquals("https://v.redd.it/abc/DASH_AUDIO_128.mp4", best.media[0].audio)
        val capped = Sites.parseMpd(mpd, "https://v.redd.it/abc", 720, "t") as Resolved.Found
        assertEquals("https://v.redd.it/abc/DASH_720.mp4", capped.media[0].url)
        assertNull(Sites.parseMpd("<MPD/>", "https://v.redd.it/abc", 0, "t"))
    }
}
