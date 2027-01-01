package com.steefyo.celluloid

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.VideoFrameDecoder
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class CelluloidApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Store.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(DownloadService.PROGRESS, "Downloads in progress", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(DownloadService.DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT))
        // yt-dlp and ffmpeg unpack themselves on first start; that takes a moment, so off the main thread.
        CoroutineScope(Dispatchers.IO).launch {
            try {
                YoutubeDL.getInstance().init(this@CelluloidApp)
                FFmpeg.getInstance().init(this@CelluloidApp)
                Engine.ready(YoutubeDL.getInstance().version(this@CelluloidApp) ?: "bundled")
                // Sites change their pages every few weeks; the copy in the APK is already months old on day one.
                if (Prefs.now.autoUpdate && System.currentTimeMillis() - Prefs.lastUpdate > 24 * 3600_000L) {
                    Log.i(TAG, "yt-dlp: " + Engine.update(this@CelluloidApp))
                }
            } catch (e: Exception) {
                Log.e(TAG, "yt-dlp failed to start", e)
                Engine.failed(e.message ?: "yt-dlp failed to start")
            }
        }
    }

    override fun newImageLoader() = ImageLoader.Builder(this)
        .components { add(VideoFrameDecoder.Factory()); add(GifDecoder.Factory()) }
        .crossfade(true)
        .build()

    companion object { const val TAG = "Celluloid" }
}
