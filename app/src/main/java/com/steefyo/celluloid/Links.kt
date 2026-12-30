package com.steefyo.celluloid

import java.net.URI
import java.util.Locale

/** Reading links out of shared text and telling what they point at. Pure functions, covered by LinksTest. */
object Links {
    private val urlPattern = Regex("""https?://[^\s<>"'\u00A0]+""")
    private val videoExt = setOf("mp4", "m4v", "mov", "webm", "mkv", "gif", "3gp", "ts", "m3u8")
    private const val MAX_NAME = 80

    /** The first web address in [text], without a trailing bracket or full stop from the sentence around it. */
    fun extract(text: CharSequence?): String? {
        val raw = text?.let { urlPattern.find(it)?.value } ?: return null
        var url = raw
        while (url.isNotEmpty() && url.last() in ".,;:!?)]}>'\"") url = url.dropLast(1)
        // Imgur's .gifv pages are mp4 files with a different name.
        if (url.endsWith(".gifv")) url = url.removeSuffix(".gifv") + ".mp4"
        return url
    }

    /** The site, as a corner label: "X.COM", "REDDIT.COM". */
    fun host(url: String): String {
        val h = runCatching { URI(url).host }.getOrNull() ?: return "LINK"
        return h.removePrefix("www.").removePrefix("m.").removePrefix("old.").removePrefix("mobile.").uppercase(Locale.ROOT)
    }

    fun extension(url: String): String? {
        val path = runCatching { URI(url).path }.getOrNull() ?: return null
        val name = path.substringAfterLast('/')
        return name.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it.isNotEmpty() && it.length <= 4 }
    }

    /** True when the address names a media file itself, so no site extractor is needed. */
    fun looksDirect(url: String) = extension(url) in videoExt && extension(url) != "m3u8"

    fun mimeFor(ext: String?) = when (ext?.lowercase(Locale.ROOT)) {
        "gif" -> "image/gif"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "3gp" -> "video/3gpp"
        "m4v", "mp4", null -> "video/mp4"
        else -> "video/$ext"
    }

    fun extFor(mime: String?) = when (mime?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()) {
        "image/gif" -> "gif"
        "video/webm" -> "webm"
        "video/x-matroska" -> "mkv"
        "video/quicktime" -> "mov"
        "video/3gpp" -> "3gp"
        else -> "mp4"
    }

    /** A file name Android accepts: no path characters, not too long, never empty. */
    fun fileName(title: String, ext: String): String {
        val clean = title.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), " ").replace(Regex("\\s+"), " ").trim().trim('.')
        val base = (if (clean.isEmpty()) "Celluloid ${System.currentTimeMillis() / 1000}" else clean).take(MAX_NAME).trim()
        return "$base.$ext"
    }

    /** The last path segment of a direct link, without its extension, as a title. */
    fun titleFromUrl(url: String): String {
        val name = runCatching { URI(url).path }.getOrNull()?.substringAfterLast('/')?.substringBeforeLast('.') ?: ""
        return java.net.URLDecoder.decode(name, "UTF-8").replace(Regex("[_+-]+"), " ").trim()
    }

    /** Media addresses found in a web page: Open Graph video, Twitter player stream, or a plain video tag. */
    fun findInHtml(html: String, pageUrl: String): String? {
        val meta = listOf("og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream")
        for (key in meta) {
            val m = Regex("""<meta[^>]+(?:property|name)=["']$key["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
                ?: Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$key["']""", RegexOption.IGNORE_CASE).find(html)
            m?.groupValues?.get(1)?.let { return absolute(unescape(it), pageUrl) }
        }
        Regex("""<(?:video|source)[^>]+src=["']([^"']+\.(?:mp4|webm|gif)[^"']*)["']""", RegexOption.IGNORE_CASE).find(html)
            ?.groupValues?.get(1)?.let { return absolute(unescape(it), pageUrl) }
        return null
    }

    fun pageTitle(html: String): String? =
        Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.let(::unescape)
            ?: Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.let(::unescape)?.trim()

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")

    private fun absolute(href: String, base: String) = runCatching { URI(base).resolve(href).toString() }.getOrDefault(href)
}
