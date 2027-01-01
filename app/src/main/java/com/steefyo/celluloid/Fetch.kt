package com.steefyo.celluloid

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject

class Failure(message: String) : Exception(message)
private class UnsupportedSite(message: String) : Exception(message)

/** What a finished job left in the phone's gallery. */
data class Saved(val uri: Uri, val mime: String, val bytes: Long, val title: String, val duration: Int)

/**
 * Gets the media behind a link or a shared file into Movies/Celluloid, trying one road after another:
 * a plain file link, a site reader of our own (X, Reddit), yt-dlp with the user's sign-in cookies, and last the page's
 * own video tags. Also runs the GIF and resize jobs on files already saved.
 */
object Fetch {
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build()
    private val cancelled: MutableSet<String> = Collections.synchronizedSet(HashSet())

    fun cancel(id: String) {
        cancelled += id
        runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
    }

    suspend fun run(context: Context, item: Item, report: (Float, String) -> Unit): Saved = withContext(Dispatchers.IO) {
        cancelled -= item.id
        val job = File(context.cacheDir, "jobs/${item.id}").apply { mkdirs() }
        try {
            when (item.op) {
                "gif" -> convert(context, item, job, report)
                "resize" -> convert(context, item, job, report)
                else -> when {
                    item.file != null -> fromFile(context, File(item.file), item.title, item.mime)
                    else -> fromLink(context, item, item.url, job, report, depth = 0)
                }
            }
        } finally {
            job.deleteRecursively()
        }
    }

    private fun fromLink(context: Context, item: Item, url: String, job: File, report: (Float, String) -> Unit, depth: Int): Saved {
        if (depth > 3) throw Failure("The link goes round in circles")
        if (Links.looksDirect(url)) return direct(context, item, url, job, Links.titleFromUrl(url), report)

        // Our own readers first: they know GIFs from videos and need no Python.
        var siteProblem: Failure? = null
        try {
            when (val r = resolve(context, item, url, report)) {
                is Resolved.Follow -> return fromLink(context, item, r.url, job, report, depth + 1)
                is Resolved.Found -> if (r.media.isNotEmpty()) return fromMedia(context, item, r.media, job, report)
                null -> Unit
            }
        } catch (e: Failure) {
            siteProblem = e
        }

        try {
            return ytdlp(context, item, url, job, report)
        } catch (e: UnsupportedSite) {
            Log.i(CelluloidApp.TAG, "yt-dlp does not know ${Links.host(url)}; reading the page")
        } catch (e: Failure) {
            // yt-dlp's error is usually the same wall our reader hit; the reader's words are the better ones.
            if (siteProblem != null) throw siteProblem
            if ("No video in this post" != e.message) throw e
        }
        report(-1f, "READING PAGE")
        val html = get(url).use { r ->
            if (!r.isSuccessful) throw siteProblem ?: Failure("The page answered ${r.code}")
            r.body?.string() ?: ""
        }
        val media = Links.findInHtml(html, url) ?: throw siteProblem ?: Failure("No video found on this page")
        return direct(context, item, media, job, Links.pageTitle(html) ?: Links.titleFromUrl(media), report)
    }

    /** X and Reddit without yt-dlp. Returns null for other sites. */
    private fun resolve(context: Context, item: Item, url: String, report: (Float, String) -> Unit): Resolved? {
        val max = Prefs.now.maxHeight
        Sites.tweetId(url)?.let { id ->
            report(-1f, "ASKING X")
            return get(Sites.fxtwitterUrl(id)).use { r ->
                val body = r.body?.string().orEmpty()
                if (r.code == 404) throw Failure("This post is gone or private")
                if (!r.isSuccessful) throw Failure("X answered ${r.code}")
                Sites.parseTweet(body, max)?.let { res -> if (res is Resolved.Found && res.media.isEmpty()) throw Failure("No video or GIF in this post") else res }
            }
        }
        Sites.vredditId(url)?.let { id ->
            if (url.contains("DASHPlaylist.mpd")) return mpd(url, id, item.title.ifBlank { "Reddit video $id" }, max)
            return mpd(Sites.vredditMpd(id), id, item.title.ifBlank { "Reddit video $id" }, max)
        }
        if (Sites.isReddit(url)) {
            report(-1f, "ASKING REDDIT")
            var target = url
            if (Sites.isRedditShare(url)) {
                // The app's share links point at the post by way of a redirect.
                target = client.newBuilder().followRedirects(false).build().newCall(request(url)).execute().use { it.header("Location") } ?: url
            }
            val id = Sites.redditId(target) ?: Sites.vredditId(target)?.let { return mpd(Sites.vredditMpd(it), it, "Reddit video $it", max) } ?: return null
            get(Sites.redditJsonUrl(id)).use { r ->
                val body = r.body?.string().orEmpty()
                if (r.code in listOf(401, 403) || body.trimStart().startsWith("<")) {
                    val signedIn = Cookies.signedIn(Cookies.Site.Reddit)
                    throw Failure(if (signedIn) "Reddit refused even when signed in; try signing in again" else "Reddit asks for a sign-in here · Settings → Sign in to Reddit")
                }
                if (r.code == 404) throw Failure("This post is gone")
                if (!r.isSuccessful) throw Failure("Reddit answered ${r.code}")
                return Sites.parseRedditPost(body, max)?.let { res ->
                    if (res is Resolved.Found && res.media.isEmpty()) throw Failure("No video or GIF in this post") else res
                }
            }
        }
        return null
    }

    private fun mpd(mpdUrl: String, id: String, title: String, max: Int): Resolved {
        get(mpdUrl).use { r ->
            if (r.code == 403) throw Failure("Reddit's video server refused; the post may be gone")
            if (!r.isSuccessful) throw Failure("Reddit's video server answered ${r.code}")
            return Sites.parseMpd(r.body?.string().orEmpty(), "https://v.redd.it/$id", max, title) ?: throw Failure("No video in this Reddit post")
        }
    }

    /** Downloads what a site reader found: the first item here, the rest as jobs of their own. */
    private fun fromMedia(context: Context, item: Item, media: List<Media>, job: File, report: (Float, String) -> Unit): Saved {
        media.drop(1).forEach { extra ->
            DownloadService.enqueue(context, url = extra.url, title = extra.title, source = item.source, gif = extra.gif)
        }
        val m = media.first()
        Store.update(item.id) { it.copy(title = m.title) }
        val video = download(m.url, File(job, "video.mp4"), item.id, report)
        var file = video
        var duration = m.duration
        if (m.audio != null) {
            report(-1f, "SOUND")
            val audio = runCatching { download(m.audio, File(job, "audio.mp4"), item.id, report) }.getOrNull()
            if (audio != null && audio.length() > 0) {
                report(-1f, "MERGING")
                val merged = File(job, "merged.mp4")
                FF.mux(context, video, audio, merged) { item.id in cancelled }
                file = merged
            }
        }
        if (duration == 0) duration = durationOf(file)
        // A "GIF" on X or Reddit is a silent mp4; make the real thing unless the setting says to keep the mp4.
        val wantGif = m.gif && Prefs.now.gifAsGif && !m.url.substringBefore('?').endsWith(".gif")
        if (wantGif) {
            report(-1f, "MAKING GIF")
            val gif = File(job, "out.gif")
            FF.toGif(context, file, gif, Prefs.now.gifWidth, 15, duration, { item.id in cancelled }) { report(it, "MAKING GIF ${(it * 100).toInt()}%") }
            return save(context, gif, m.title, "image/gif")
        }
        val mime = if (m.url.substringBefore('?').endsWith(".gif")) "image/gif" else "video/mp4"
        return save(context, file, m.title, mime).let { if (duration > 0) it.copy(duration = duration) else it }
    }

    /** The GIF and resize jobs: the saved file goes through ffmpeg into a new file beside it. */
    private fun convert(context: Context, item: Item, job: File, report: (Float, String) -> Unit): Saved {
        val source = item.from?.let(Uri::parse) ?: throw Failure("The source file is gone")
        val input = File(job, "in.${Links.extFor(item.mime)}")
        report(-1f, "READING")
        context.contentResolver.openInputStream(source)?.use { i -> input.outputStream().use { i.copyTo(it) } } ?: throw Failure("The source file is gone")
        val duration = durationOf(input)
        return if (item.op == "gif") {
            report(-1f, "MAKING GIF")
            val out = File(job, "out.gif")
            FF.toGif(context, input, out, item.param.takeIf { it > 0 } ?: Prefs.now.gifWidth, 15, duration, { item.id in cancelled }) { report(it, "MAKING GIF ${(it * 100).toInt()}%") }
            save(context, out, item.title, "image/gif")
        } else {
            report(-1f, "RESIZING")
            val out = File(job, "out.mp4")
            FF.resize(context, input, out, item.param, duration, { item.id in cancelled }) { report(it, "RESIZING ${(it * 100).toInt()}%") }
            save(context, out, item.title, "video/mp4").copy(duration = duration)
        }
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", UA).apply {
        Cookies.header(url)?.let { header("Cookie", it) }
    }.build()

    private fun get(url: String): Response = client.newCall(request(url)).execute()

    /** A plain file link: stream it down with a progress figure from Content-Length. */
    private fun direct(context: Context, item: Item, url: String, job: File, title: String, report: (Float, String) -> Unit): Saved {
        get(url).use { r ->
            if (!r.isSuccessful) throw Failure("The server answered ${r.code}")
            val type = r.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            if (type != null && type.startsWith("text/")) throw Failure("The link is a page, not a video")
            val mime = if (type != null && (type.startsWith("video/") || type == "image/gif")) type else Links.mimeFor(Links.extension(url))
            val ext = Links.extFor(mime)
            val out = File(job, "media.$ext")
            val total = r.body?.contentLength() ?: -1L
            r.body?.byteStream()?.use { copy(it, out, total, item.id, report) } ?: throw Failure("Empty answer")
            return save(context, out, title, mime)
        }
    }

    private fun download(url: String, out: File, id: String, report: (Float, String) -> Unit): File {
        get(url).use { r ->
            if (!r.isSuccessful) throw Failure("The video server answered ${r.code}")
            val total = r.body?.contentLength() ?: -1L
            r.body?.byteStream()?.use { copy(it, out, total, id, report) } ?: throw Failure("Empty answer")
        }
        return out
    }

    private fun copy(input: InputStream, out: File, total: Long, id: String, report: (Float, String) -> Unit) {
        out.outputStream().use { o ->
            val buf = ByteArray(64 * 1024)
            var done = 0L
            var lastTick = 0L
            while (true) {
                if (id in cancelled) throw Failure("Cancelled")
                val n = input.read(buf)
                if (n < 0) break
                o.write(buf, 0, n)
                done += n
                val now = System.currentTimeMillis()
                if (now - lastTick > 250) {
                    lastTick = now
                    if (total > 0) report(done.toFloat() / total, "${Format.bytes(done)} OF ${Format.bytes(total)}")
                    else report(-1f, Format.bytes(done))
                }
            }
        }
    }

    /** Any of the ~1800 sites yt-dlp knows, with the user's sign-in cookies when there are any. */
    private fun ytdlp(context: Context, item: Item, url: String, job: File, report: (Float, String) -> Unit): Saved {
        val engine = Engine.state.value
        if (!engine.ready) throw Failure(engine.error ?: "The downloader is still starting; try again in a moment")
        val h = Prefs.now.maxHeight
        val height = if (h > 0) "[height<=$h]" else ""
        val request = YoutubeDLRequest(url).apply {
            addOption("-o", File(job, "%(id)s.%(ext)s").absolutePath)
            addOption("-f", "bv*$height[ext=mp4]+ba[ext=m4a]/b$height[ext=mp4]/bv*$height+ba/b$height/b")
            addOption("--merge-output-format", "mp4")
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("--no-warnings")
            addOption("--print-json")
            addOption("--socket-timeout", "30")
            addOption("--retries", "3")
            Cookies.file(context).takeIf { it.exists() }?.let { addOption("--cookies", it.absolutePath) }
        }
        report(-1f, "ASKING ${Links.host(url)}")
        val response = try {
            YoutubeDL.getInstance().execute(request, item.id) { progress, eta, _ ->
                if (progress >= 0f) report(progress / 100f, "${progress.toInt()}%" + if (eta > 0) " · ${Format.seconds(eta.toInt())} LEFT" else "")
            }
        } catch (e: Exception) {
            if (item.id in cancelled) throw Failure("Cancelled")
            Log.w(CelluloidApp.TAG, "yt-dlp: ${e.message}")
            throw explain(e.message ?: "yt-dlp failed", Links.host(url))
        }
        val json = response.out.lineSequence().lastOrNull { it.trimStart().startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
        val file = job.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }?.maxByOrNull { it.length() }
            ?: throw Failure("yt-dlp finished without a file")
        val title = json?.optString("title")?.takeIf { it.isNotBlank() } ?: Links.titleFromUrl(url)
        val mime = Links.mimeFor(file.extension)
        report(-1f, "SAVING")
        return save(context, file, title, mime).let { if (json != null) it.copy(duration = json.optDouble("duration", it.duration.toDouble()).toInt()) else it }
    }

    /** Turns yt-dlp's stderr into one sentence the sheet can show. */
    private fun explain(message: String, host: String): Exception {
        val m = message.lowercase()
        val last = message.lines().lastOrNull { "ERROR" in it }?.substringAfter("ERROR:")?.trim()?.substringAfter("] ")?.take(160)
        return when {
            "unsupported url" in m || "is not a valid url" in m -> UnsupportedSite(message)
            "authentication is required" in m || "login required" in m || "log in" in m || "sign in" in m || "use --cookies" in m ->
                Failure(if (host.contains("reddit")) "Reddit asks for a sign-in here · Settings → Sign in to Reddit"
                else if (host.contains("x.com") || host.contains("twitter")) "This post needs a sign-in · Settings → Sign in to X"
                else "This post needs a sign-in to $host, which Celluloid does not have")
            "no video could be found" in m || "no video formats" in m || "no media" in m || "does not contain" in m -> Failure("No video in this post")
            "geo" in m || "not available in your" in m -> Failure("Not available in your country")
            "unable to download webpage" in m || "name resolution" in m || "network is unreachable" in m -> Failure("No connection")
            "http error 404" in m || "not found" in m || "has been removed" in m || "deleted" in m -> Failure("This post is gone")
            "http error 429" in m || "rate-limit" in m || "rate limit" in m -> Failure("The site asked to slow down; try later")
            else -> Failure(last ?: "Download failed")
        }
    }

    /** A file another app shared: it was copied into our cache by ShareActivity. */
    private fun fromFile(context: Context, file: File, title: String, mime: String?): Saved {
        if (!file.exists()) throw Failure("The shared file is gone")
        val type = mime?.takeIf { it.startsWith("video/") && !it.endsWith("*") || it == "image/gif" } ?: Links.mimeFor(file.extension)
        return save(context, file, title.ifBlank { file.nameWithoutExtension }, type).also { file.delete() }
    }

    private fun durationOf(file: File): Int = runCatching {
        MediaMetadataRetriever().use { it.setDataSource(file.absolutePath); (it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L) / 1000 }
    }.getOrDefault(0L).toInt()

    /** Writes [file] into the public gallery and returns where it landed. GIFs go to Pictures, video to Movies. */
    private fun save(context: Context, file: File, title: String, mime: String): Saved {
        val gif = mime == "image/gif"
        val name = Links.fileName(title, Links.extFor(mime))
        val collection = if (gif) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (gif) "Pictures/Celluloid" else "Movies/Celluloid")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: throw Failure("Could not create the file")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: throw Failure("Could not write the file")
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        val duration = if (gif) 0 else durationOf(file)
        return Saved(uri, mime, file.length(), name.substringBeforeLast('.'), duration)
    }
}

object Format {
    fun bytes(b: Long): String = when {
        b >= 1_000_000_000 -> "%.1f GB".format(b / 1e9)
        b >= 1_000_000 -> "%.1f MB".format(b / 1e6)
        b >= 1_000 -> "%d KB".format(b / 1000)
        else -> "$b B"
    }

    fun seconds(s: Int): String = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)

    fun day(ms: Long): String = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.ENGLISH).format(java.util.Date(ms)).uppercase(java.util.Locale.ROOT)
}
