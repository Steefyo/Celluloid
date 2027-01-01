package com.steefyo.celluloid

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Works through the queue one item at a time, with a progress notification, and stops when the queue is empty. */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<String>(Channel.UNLIMITED)
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ServiceCompat.startForeground(this, FOREGROUND_ID, progress(null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        scope.launch {
            for (id in queue) {
                running = true
                process(id)
                running = false
                if (queue.isEmpty) stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            CANCEL -> intent.getStringExtra(ID)?.let { id ->
                Fetch.cancel(id)
                Store.update(id) { if (it.active) it.copy(status = Status.Failed, detail = "Cancelled", progress = -1f) else it }
            }
            else -> intent?.getStringExtra(ID)?.let { queue.trySend(it) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun process(id: String) {
        val item = Store.get(id) ?: return
        if (!item.active) return
        Store.update(id) { it.copy(status = Status.Fetching, detail = "STARTING", progress = -1f) }
        notify(FOREGROUND_ID, progress(Store.get(id)))
        var lastNotified = 0L
        try {
            val saved = Fetch.run(this, item) { p, detail ->
                Store.update(id) { it.copy(progress = p, detail = detail, status = if (detail == "SAVING") Status.Saving else Status.Fetching) }
                val now = System.currentTimeMillis()
                if (now - lastNotified > 500) { lastNotified = now; notify(FOREGROUND_ID, progress(Store.get(id))) }
            }
            Store.update(id) {
                it.copy(status = Status.Done, progress = 1f, detail = "", uri = saved.uri.toString(), mime = saved.mime, bytes = saved.bytes,
                    title = saved.title, duration = saved.duration)
            }
            notify(id.hashCode(), done(Store.get(id)!!))
        } catch (e: Exception) {
            if (Store.get(id)?.detail == "Cancelled") return
            Log.w(CelluloidApp.TAG, "Download failed: ${item.url}", e)
            val why = (e as? Failure)?.message ?: e.message?.take(120) ?: "Download failed"
            Store.update(id) { it.copy(status = Status.Failed, detail = why, progress = -1f) }
            notify(id.hashCode(), failed(Store.get(id)!!))
        }
    }

    private fun notify(id: Int, n: android.app.Notification) {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            NotificationManagerCompat.from(this).notify(id, n)
    }

    private fun open() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun progress(item: Item?) = NotificationCompat.Builder(this, PROGRESS)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(0xFFFF4D64.toInt())
        .setContentTitle(item?.title?.ifBlank { null } ?: item?.source ?: "Celluloid")
        .setContentText(item?.detail?.ifBlank { null } ?: "Preparing")
        .setProgress(100, ((item?.progress ?: -1f) * 100).toInt().coerceIn(0, 100), (item?.progress ?: -1f) < 0f)
        .setOnlyAlertOnce(true).setOngoing(true).setContentIntent(open())
        .apply {
            if (item != null) addAction(0, "Cancel", PendingIntent.getService(this@DownloadService, item.id.hashCode(),
                Intent(this@DownloadService, DownloadService::class.java).setAction(CANCEL).putExtra(ID, item.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        .build()

    private fun done(item: Item) = NotificationCompat.Builder(this, DONE)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(0xFFFF4D64.toInt())
        .setContentTitle(item.title)
        .setContentText("Saved · ${item.source} · ${Format.bytes(item.bytes)}")
        .setContentIntent(PendingIntent.getActivity(this, item.id.hashCode(), view(item), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .setAutoCancel(true)
        .build()

    private fun failed(item: Item) = NotificationCompat.Builder(this, DONE)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(0xFFFF4D64.toInt())
        .setContentTitle("Not saved · ${item.source}")
        .setContentText(item.detail)
        .setContentIntent(open())
        .setAutoCancel(true)
        .build()

    companion object {
        const val PROGRESS = "progress"
        const val DONE = "done"
        const val ID = "id"
        const val CANCEL = "com.steefyo.celluloid.CANCEL"
        private const val FOREGROUND_ID = 1

        /** Adds a link, or a file already copied into our cache, to the library and starts the service. */
        fun enqueue(context: Context, url: String? = null, file: java.io.File? = null, title: String = "", mime: String? = null, source: String? = null, gif: Boolean = false): Item {
            val item = Item(url = url ?: "", file = file?.absolutePath, source = source ?: if (url != null) Links.host(url) else "SHARED FILE", title = title, mime = mime,
                detail = if (gif) "gif" else "")
            Store.add(item)
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java).putExtra(ID, item.id))
            return item
        }

        /** A GIF or a smaller copy made from a saved item. [param] is the GIF width or the new height in pixels. */
        fun convert(context: Context, from: Item, op: String, param: Int): Item {
            val suffix = if (op == "gif") "GIF" else "${param}p"
            val item = Item(url = from.url, source = from.source, title = "${from.title} · $suffix", op = op, param = param, from = from.uri, mime = from.mime)
            Store.add(item)
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java).putExtra(ID, item.id))
            return item
        }

        fun retry(context: Context, item: Item) {
            Store.update(item.id) { it.copy(status = Status.Queued, detail = "", progress = -1f) }
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java).putExtra(ID, item.id))
        }

        fun cancel(context: Context, id: String) =
            context.startService(Intent(context, DownloadService::class.java).setAction(CANCEL).putExtra(ID, id))

        fun view(item: Item) = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(item.uri), item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
