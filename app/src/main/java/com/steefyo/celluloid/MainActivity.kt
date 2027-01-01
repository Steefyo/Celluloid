package com.steefyo.celluloid

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { Library, Settings }

class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf(Screen.Library)
    private var logins by mutableStateOf(emptyMap<Cookies.Site, Boolean>())
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        savedInstanceState?.getString("screen")?.let { screen = Screen.valueOf(it) }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            val items by Store.items.collectAsStateWithLifecycle()
            val settings by Prefs.settings.collectAsStateWithLifecycle()
            val engine by Engine.state.collectAsStateWithLifecycle()
            Box(Modifier.fillMaxSize().background(Ground).grain(settings.grain).safeDrawingPadding()) {
                BackHandler(screen != Screen.Library) { screen = Screen.Library }
                when (screen) {
                    Screen.Library -> LibraryScreen(items, engine, onSettings = { screen = Screen.Settings }, onSave = ::save,
                        onOpen = ::open, onShare = ::share, onDelete = ::delete, onRetry = { DownloadService.retry(this@MainActivity, it) },
                        onCancel = { DownloadService.cancel(this@MainActivity, it.id) }, onCopy = ::copy,
                        onConvert = { item, op, param -> DownloadService.convert(this@MainActivity, item, op, param) })
                    Screen.Settings -> SettingsScreen(settings, engine, logins, onBack = { screen = Screen.Library }, onUpdate = ::updateEngine,
                        onLogin = { startActivity(Intent(this@MainActivity, LoginActivity::class.java).putExtra(LoginActivity.SITE, it.name)) },
                        onLogout = { Cookies.signOut(this@MainActivity, it); refreshLogins() })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshLogins()
    }

    private fun refreshLogins() { logins = Cookies.Site.entries.associateWith { Cookies.signedIn(it) } }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("screen", screen.name)
    }

    private fun save(text: String) {
        val url = Links.extract(text) ?: run { say("That is not a link"); return }
        DownloadService.enqueue(this, url)
    }

    private fun open(item: Item) {
        if (item.uri == null) return
        runCatching { startActivity(DownloadService.view(item)) }.onFailure { say("No app can play this") }
    }

    private fun share(item: Item) {
        if (item.uri == null) return
        val send = Intent(Intent.ACTION_SEND).setType(item.mime ?: "video/*").putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse(item.uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, item.title))
    }

    private fun copy(item: Item) {
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText("link", item.url))
        if (Build.VERSION.SDK_INT < 33) say("Link copied")
    }

    /** Removes the file from the gallery too; the library row goes with it. */
    private fun delete(item: Item) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { item.uri?.let { runCatching { contentResolver.delete(android.net.Uri.parse(it), null, null) } } }
            Store.remove(item.id)
        }
    }

    private fun updateEngine() {
        lifecycleScope.launch { say(withContext(Dispatchers.IO) { Engine.update(this@MainActivity) }) }
    }

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
