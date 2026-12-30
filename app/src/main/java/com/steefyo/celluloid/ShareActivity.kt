package com.steefyo.celluloid

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Receives "Share" from any app: a link in text, or a video or GIF file. Shows a sheet over the sender. */
class ShareActivity : ComponentActivity() {
    private var phase by mutableStateOf(Phase.Asking)
    private var url: String? = null
    private var streams: List<Uri> = emptyList()

    enum class Phase { Asking, Copying, Queued }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)

        streams = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
            else -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
        url = if (intent.action == Intent.ACTION_VIEW) intent.dataString
        else Links.extract(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)) ?: Links.extract(intent.getStringExtra(Intent.EXTRA_SUBJECT))
        if (streams.isEmpty() && url == null) {
            Toast.makeText(this, "Nothing to save in that share", Toast.LENGTH_SHORT).show()
            finish(); return
        }

        val label = url?.let(Links::host) ?: if (streams.size == 1) "SHARED FILE" else "${streams.size} FILES"
        val what = url ?: (streams.firstOrNull()?.let { name(it) } ?: "")
        if (!Prefs.now.askFirst) start()
        setContent {
            ShareSheet(source = label, what = what, phase = phase, onStart = ::start, onDismiss = ::finish, onOpenApp = {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish()
            })
        }
    }

    private fun start() {
        if (phase != Phase.Asking) return
        url?.let { DownloadService.enqueue(this, url = it) }
        if (streams.isEmpty()) { phase = Phase.Queued; closeSoon(); return }
        // The sender's permission on these files ends with this activity, so copy them first.
        phase = Phase.Copying
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                streams.forEach { uri ->
                    runCatching {
                        val mime = contentResolver.getType(uri) ?: intent.type
                        val title = name(uri).substringBeforeLast('.')
                        val copy = File(cacheDir, "shared/${System.nanoTime()}.${Links.extFor(mime)}").apply { parentFile?.mkdirs() }
                        contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } }
                        DownloadService.enqueue(this@ShareActivity, file = copy, title = title, mime = mime)
                    }
                }
            }
            phase = Phase.Queued
            closeSoon()
        }
    }

    private fun closeSoon() = lifecycleScope.launch { kotlinx.coroutines.delay(1400); if (!isFinishing) finish() }

    private fun name(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "video"

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0) else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
