package com.steefyo.celluloid

import org.json.JSONObject

/** One piece of media a site resolver found. [audio] is a separate track to mux in, as Reddit serves it. */
data class Media(
    val url: String,
    val gif: Boolean,
    val title: String,
    val audio: String? = null,
    val height: Int = 0,
    val duration: Int = 0,
)

/** What a resolver says about a link: media to fetch, another link to follow, or nothing it knows. */
sealed class Resolved {
    data class Found(val media: List<Media>) : Resolved()
    data class Follow(val url: String) : Resolved()
}

/**
 * Site-specific readers that work without yt-dlp: X through the fxtwitter API, Reddit through its JSON and its
 * v.redd.it DASH manifests. Pure parsing lives here, tested in SitesTest; the fetching is passed in.
 */
object Sites {
    private val tweet = Regex("""https?://(?:www\.|mobile\.)?(?:x|twitter|fxtwitter|vxtwitter|fixupx)\.com/(?:i/web|i|[A-Za-z0-9_]+)/status(?:es)?/(\d+)""")
    private val redditPost = Regex("""https?://(?:[a-z]+\.)?reddit(?:media)?\.com/(?:r/[^/]+/|user/[^/]+/)?comments/([a-z0-9]+)""")
    private val redditShort = Regex("""https?://redd\.it/([a-z0-9]+)""")
    private val redditShare = Regex("""https?://(?:[a-z]+\.)?reddit\.com/r/[^/]+/s/[A-Za-z0-9]+""")
    private val vreddit = Regex("""https?://v\.redd\.it/([a-z0-9]+)""")
    private val twimgSize = Regex("""/(\d+)x(\d+)/""")

    fun tweetId(url: String) = tweet.find(url)?.groupValues?.get(1)
    fun redditId(url: String) = redditPost.find(url)?.groupValues?.get(1) ?: redditShort.find(url)?.groupValues?.get(1)
    fun isRedditShare(url: String) = redditShare.containsMatchIn(url)
    fun vredditId(url: String) = vreddit.find(url)?.groupValues?.get(1)
    fun isReddit(url: String) = redditId(url) != null || isRedditShare(url) || vredditId(url) != null

    fun fxtwitterUrl(id: String) = "https://api.fxtwitter.com/status/$id"
    fun redditJsonUrl(id: String) = "https://www.reddit.com/comments/$id.json?raw_json=1"
    fun vredditMpd(id: String) = "https://v.redd.it/$id/DASHPlaylist.mpd"

    /** The media in an fxtwitter answer. GIFs on X are silent mp4 files marked "gif". */
    fun parseTweet(json: String, maxHeight: Int): Resolved? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val tweet = root.optJSONObject("tweet") ?: return null
        if (tweet.optString("type") == "tombstone") throw Failure(tweet.optString("message").ifBlank { "This post is unavailable" })
        val author = tweet.optJSONObject("author")?.optString("name").orEmpty()
        val text = tweet.optString("text").replace(Regex("""https?://t\.co/\S+"""), "").replace(Regex("\\s+"), " ").trim()
        val title = listOf(author, text).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "X post ${tweet.optString("id")}" }
        val all = tweet.optJSONObject("media")?.optJSONArray("all") ?: return Resolved.Found(emptyList())
        val media = (0 until all.length()).mapNotNull { i ->
            val m = all.getJSONObject(i)
            val kind = m.optString("type")
            if (kind != "video" && kind != "gif") return@mapNotNull null
            val variants = m.optJSONArray("variants")
            val mp4s = (0 until (variants?.length() ?: 0)).map { variants!!.getJSONObject(it) }
                .filter { it.optString("content_type") == "video/mp4" }
                .map { v -> Triple(v.optString("url"), v.optInt("bitrate"), twimgSize.find(v.optString("url"))?.groupValues?.get(2)?.toIntOrNull() ?: m.optInt("height")) }
            val fitting = mp4s.filter { maxHeight <= 0 || it.third <= maxHeight }.ifEmpty { mp4s }
            val best = fitting.maxByOrNull { it.second }
            val url = best?.first ?: m.optString("url").takeIf { it.endsWith(".mp4") || it.contains(".mp4?") } ?: return@mapNotNull null
            Media(url, kind == "gif", if (all.length() > 1) "$title (${i + 1})" else title, height = m.optInt("height"), duration = m.optInt("duration"))
        }
        return Resolved.Found(media)
    }

    /** The media in a Reddit post listing (the `.json` of a permalink). */
    fun parseRedditPost(json: String, maxHeight: Int): Resolved? {
        val root = runCatching { org.json.JSONArray(json) }.getOrNull() ?: return null
        var post = root.optJSONObject(0)?.optJSONObject("data")?.optJSONArray("children")?.optJSONObject(0)?.optJSONObject("data") ?: return null
        post.optJSONArray("crosspost_parent_list")?.optJSONObject(0)?.let { post = it }
        val title = post.optString("title").ifBlank { "Reddit post" }
        val sub = post.optString("subreddit")
        val named = if (sub.isNotBlank()) "$title · r/$sub" else title

        post.optJSONObject("secure_media")?.optJSONObject("reddit_video")?.let { v ->
            val fallback = v.optString("fallback_url")
            val id = vredditId(fallback) ?: vredditId(post.optString("url"))
            if (id != null) return Resolved.Follow(vredditMpd(id))
            if (fallback.isNotBlank()) return Resolved.Found(listOf(Media(fallback, false, named, duration = v.optInt("duration"))))
        }
        post.optJSONObject("preview")?.optJSONObject("reddit_video_preview")?.let { v ->
            val gifUrl = post.optString("url")
            if (gifUrl.endsWith(".gif")) return Resolved.Found(listOf(Media(gifUrl, true, named)))
            vredditId(v.optString("fallback_url"))?.let { return Resolved.Found(listOf(Media(v.optString("fallback_url"), true, named, duration = v.optInt("duration")))) }
        }
        post.optJSONObject("media_metadata")?.let { meta ->
            val items = mutableListOf<Media>()
            val order = post.optJSONObject("gallery_data")?.optJSONArray("items")?.let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).optString("media_id") } }
                ?: meta.keys().asSequence().toList()
            order.forEachIndexed { i, key ->
                val m = meta.optJSONObject(key) ?: return@forEachIndexed
                val s = m.optJSONObject("s") ?: return@forEachIndexed
                val gif = s.optString("gif"); val mp4 = s.optString("mp4")
                val url = gif.ifBlank { mp4 }
                if (url.isNotBlank()) items += Media(url, true, if (order.size > 1) "$named (${i + 1})" else named)
            }
            if (items.isNotEmpty()) return Resolved.Found(items)
        }
        val url = post.optString("url_overridden_by_dest").ifBlank { post.optString("url") }
        if (url.endsWith(".gif") || url.endsWith(".gifv") || url.endsWith(".mp4")) return Resolved.Found(listOf(Media(url.removeSuffix(".gifv") + if (url.endsWith(".gifv")) ".mp4" else "", url.endsWith(".gif"), named)))
        if (url.startsWith("http") && !url.contains("reddit.com") && !url.contains("redd.it")) return Resolved.Follow(url)
        return Resolved.Found(emptyList())
    }

    /** The best video file and the audio file named in a v.redd.it DASH manifest. */
    fun parseMpd(mpd: String, base: String, maxHeight: Int, title: String): Resolved? {
        val reps = Regex("""<Representation([^>]*)>(.*?)</Representation>""", RegexOption.DOT_MATCHES_ALL).findAll(mpd).mapNotNull { m ->
            val attrs = m.groupValues[1]
            val file = Regex("""<BaseURL>([^<]+)</BaseURL>""").find(m.groupValues[2])?.groupValues?.get(1) ?: return@mapNotNull null
            val mime = Regex("""mimeType="([^"]+)"""").find(attrs)?.groupValues?.get(1).orEmpty()
            val height = Regex("""height="(\d+)"""").find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val bandwidth = Regex("""bandwidth="(\d+)"""").find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            Triple(file.trim(), if (mime.startsWith("audio") || file.contains("audio", true)) -1 else height, bandwidth)
        }.toList()
        if (reps.isEmpty()) return null
        val videos = reps.filter { it.second >= 0 }
        val fitting = videos.filter { maxHeight <= 0 || it.second <= maxHeight }.ifEmpty { videos }
        val video = fitting.maxWithOrNull(compareBy({ it.second }, { it.third })) ?: return null
        val audio = reps.filter { it.second < 0 }.maxByOrNull { it.third }
        fun abs(f: String) = if (f.startsWith("http")) f else base.trimEnd('/') + "/" + f
        return Resolved.Found(listOf(Media(abs(video.first), false, title, audio?.let { abs(it.first) }, height = video.second)))
    }
}
