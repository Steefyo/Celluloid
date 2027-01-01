package com.steefyo.celluloid

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runs the ffmpeg that ships with the yt-dlp module. The executable sits in the APK's native library folder, where
 * Android allows it to run; its shared libraries were unpacked by FFmpeg.init() under the no-backup files folder.
 */
object FF {
    private fun binary(context: Context) = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
    private fun libs(context: Context) = File(context.noBackupFilesDir, "youtubedl-android/ffmpeg/usr/lib")
    fun available(context: Context) = binary(context).exists() && libs(context).isDirectory

    private val time = Regex("""time=(\d+):(\d+):(\d+(?:\.\d+)?)""")

    /** Runs ffmpeg with [args]; [progress] gets the fraction done when [duration] in seconds is known. */
    fun run(context: Context, args: List<String>, duration: Int = 0, cancelled: () -> Boolean = { false }, progress: (Float) -> Unit = {}) {
        if (!available(context)) throw Failure("ffmpeg is not ready yet; try again in a moment")
        val cmd = listOf(binary(context).absolutePath, "-hide_banner", "-nostdin", "-y") + args
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] = libs(context).absolutePath + ":" + File(context.noBackupFilesDir, "youtubedl-android/python/usr/lib").absolutePath
        pb.environment()["TMPDIR"] = context.cacheDir.absolutePath
        val process = pb.start()
        val tail = ArrayDeque<String>(12)
        val reader = Thread {
            process.inputStream.bufferedReader().forEachLine { line ->
                if (tail.size >= 12) tail.removeFirst()
                tail.addLast(line)
                if (duration > 0) time.find(line)?.let { m ->
                    val s = m.groupValues[1].toInt() * 3600 + m.groupValues[2].toInt() * 60 + m.groupValues[3].toFloat()
                    progress((s / duration).coerceIn(0f, 1f))
                }
            }
        }.apply { start() }
        while (!process.waitFor(250, TimeUnit.MILLISECONDS)) {
            if (cancelled()) { process.destroyForcibly(); throw Failure("Cancelled") }
        }
        reader.join(2000)
        if (process.exitValue() != 0) {
            Log.w(CelluloidApp.TAG, "ffmpeg failed: " + tail.joinToString("\n"))
            throw Failure("ffmpeg: " + (tail.lastOrNull { it.isNotBlank() && !it.startsWith("frame=") } ?: "exit ${process.exitValue()}").take(140))
        }
    }

    /** Puts a silent video and its audio track into one mp4 without re-encoding. */
    fun mux(context: Context, video: File, audio: File, out: File, cancelled: () -> Boolean) =
        run(context, listOf("-i", video.path, "-i", audio.path, "-c", "copy", "-map", "0:v:0", "-map", "1:a:0", "-movflags", "+faststart", out.path), cancelled = cancelled)

    /** A real animated GIF from a video: a two-pass palette for colour, [width] pixels wide, [fps] frames a second. */
    fun toGif(context: Context, input: File, out: File, width: Int, fps: Int, duration: Int, cancelled: () -> Boolean, progress: (Float) -> Unit) {
        val filter = "fps=$fps,scale=$width:-2:flags=lanczos,split[a][b];[a]palettegen=stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=4:diff_mode=rectangle"
        run(context, listOf("-i", input.path, "-vf", filter, "-loop", "0", out.path), duration, cancelled, progress)
    }

    /** Re-encodes a video so its picture is [height] pixels tall, keeping the sound. Falls back from x264 to mpeg4. */
    fun resize(context: Context, input: File, out: File, height: Int, duration: Int, cancelled: () -> Boolean, progress: (Float) -> Unit) {
        val scale = "scale=-2:$height"
        try {
            run(context, listOf("-i", input.path, "-vf", scale, "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", out.path), duration, cancelled, progress)
        } catch (e: Failure) {
            if (e.message == "Cancelled") throw e
            Log.i(CelluloidApp.TAG, "x264 failed, trying mpeg4: ${e.message}")
            run(context, listOf("-i", input.path, "-vf", scale, "-c:v", "mpeg4", "-q:v", "4", "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", out.path), duration, cancelled, progress)
        }
    }
}
