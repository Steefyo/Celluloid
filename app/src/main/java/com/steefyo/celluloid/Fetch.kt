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
import org.json.JSONObject

class Failure(message: String) : Exception(message)
private class UnsupportedSite(message: String) : Exception(message)

/** What a finished download left in the phone's gallery. */
data class Saved(val uri: Uri, val mime: String, val bytes: Long, val title: String, val duration: Int)

/** Gets the media behind a link or a shared file into Movies/Celluloid. One strategy after another. */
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
            when {
                item.file != null -> fromFile(context, File(item.file), item.title, item.mime)
                Links.looksDirect(item.url) -> direct(context, item, item.url, job, Links.titleFromUrl(item.url), report)
                else -> try {
                    ytdlp(context, item, job, report)
                } catch (e: UnsupportedSite) {
                    Log.i(CelluloidApp.TAG, "yt-dlp does not know ${item.source}; reading the page")
                    report(-1f, "READING PAGE")
                    val html = get(item.url).use { r ->
                        if (!r.isSuccessful) throw Failure("The page answered ${r.code}")
                        r.body?.string() ?: ""
                    }
                    val media = Links.findInHtml(html, item.url) ?: throw Failure("No video found on this page")
                    direct(context, item, media, job, Links.pageTitle(html) ?: Links.titleFromUrl(media), report)
                }
            }
        } finally {
            job.deleteRecursively()
        }
    }

    private fun get(url: String) = client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute()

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

    /** Any of the ~1800 sites yt-dlp knows: X, Reddit, YouTube, TikTok, Instagram and so on. */
    private fun ytdlp(context: Context, item: Item, job: File, report: (Float, String) -> Unit): Saved {
        val engine = Engine.state.value
        if (!engine.ready) throw Failure(engine.error ?: "The downloader is still starting; try again in a moment")
        val h = Prefs.now.maxHeight
        val height = if (h > 0) "[height<=$h]" else ""
        val request = YoutubeDLRequest(item.url).apply {
            addOption("-o", File(job, "%(id)s.%(ext)s").absolutePath)
            addOption("-f", "bv*$height[ext=mp4]+ba[ext=m4a]/b$height[ext=mp4]/bv*$height+ba/b$height/b")
            addOption("--merge-output-format", "mp4")
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("--no-warnings")
            addOption("--print-json")
            addOption("--user-agent", UA)
            addOption("--socket-timeout", "30")
            addOption("--retries", "3")
        }
        report(-1f, "ASKING ${item.source}")
        val response = try {
            YoutubeDL.getInstance().execute(request, item.id) { progress, eta, _ ->
                if (progress >= 0f) report(progress / 100f, "${progress.toInt()}%" + if (eta > 0) " · ${Format.seconds(eta.toInt())} LEFT" else "")
            }
        } catch (e: Exception) {
            if (item.id in cancelled) throw Failure("Cancelled")
            throw explain(e.message ?: "yt-dlp failed")
        }
        val json = response.out.lineSequence().lastOrNull { it.trimStart().startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
        val file = job.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }?.maxByOrNull { it.length() }
            ?: throw Failure("yt-dlp finished without a file")
        val title = json?.optString("title")?.takeIf { it.isNotBlank() } ?: Links.titleFromUrl(item.url)
        val mime = Links.mimeFor(file.extension)
        report(-1f, "SAVING")
        return save(context, file, title, mime).let { if (json != null) it.copy(duration = json.optDouble("duration", it.duration.toDouble()).toInt()) else it }
    }

    /** Turns yt-dlp's stderr into one sentence the sheet can show. */
    private fun explain(message: String): Exception {
        val m = message.lowercase()
        return when {
            "unsupported url" in m || "is not a valid url" in m -> UnsupportedSite(message)
            "login" in m || "sign in" in m || "cookies" in m || "private" in m || "nsfw" in m -> Failure("This post needs a login; Celluloid cannot see it")
            "no video" in m || "no media" in m || "does not contain" in m || "no formats" in m -> Failure("No video in this post")
            "geo" in m || "not available in your" in m -> Failure("Not available in your country")
            "unable to download webpage" in m || "name resolution" in m || "network" in m -> Failure("No connection")
            "404" in m || "not found" in m || "removed" in m || "deleted" in m -> Failure("This post is gone")
            "429" in m || "rate" in m -> Failure("The site asked to slow down; try later")
            else -> Failure(message.lines().lastOrNull { "ERROR" in it }?.substringAfter("ERROR:")?.trim()?.take(140) ?: "Download failed")
        }
    }

    /** A file another app shared: it was copied into our cache by ShareActivity. */
    private fun fromFile(context: Context, file: File, title: String, mime: String?): Saved {
        if (!file.exists()) throw Failure("The shared file is gone")
        val type = mime?.takeIf { it.startsWith("video/") && !it.endsWith("*") || it == "image/gif" } ?: Links.mimeFor(file.extension)
        return save(context, file, title.ifBlank { file.nameWithoutExtension }, type).also { file.delete() }
    }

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
        val duration = if (gif) 0 else runCatching {
            MediaMetadataRetriever().use { it.setDataSource(file.absolutePath); (it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L) / 1000 }
        }.getOrDefault(0L).toInt()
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
