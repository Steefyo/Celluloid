package com.steefyo.celluloid

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A sign-in page for one site inside the app. The cookies stay in the system WebView and go to yt-dlp as a file. */
class LoginActivity : ComponentActivity() {
    private var signedIn by mutableStateOf(false)
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        val site = Cookies.Site.valueOf(intent.getStringExtra(SITE) ?: Cookies.Site.Reddit.name)
        signedIn = Cookies.signedIn(site)
        setContent {
            Column(Modifier.fillMaxSize().background(Ground).safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    IconPress("Back", onClick = { finish() }) { iconBack(it) }
                    Label(if (signedIn) "Signed in" else "Sign in to ${site.label}", color = if (signedIn) Accent else Muted)
                    Press(if (signedIn) "Done" else "Skip", height = 36.dp, onClick = { save(); finish() })
                }
                Rule(color = Accent)
                Box(Modifier.fillMaxSize()) {
                    AndroidView(factory = { ctx ->
                        WebView(ctx).apply {
                            web = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (!signedIn && Cookies.signedIn(site)) {
                                        signedIn = true
                                        save()
                                        lifecycleScope.launch { delay(1200); if (!isFinishing) finish() }
                                    }
                                }
                            }
                            loadUrl(if (signedIn) site.home else site.login)
                        }
                    }, Modifier.fillMaxSize())
                }
            }
        }
    }

    private fun save() {
        CookieManager.getInstance().flush()
        Cookies.export(this)
    }

    override fun onDestroy() {
        web?.destroy()
        super.onDestroy()
    }

    companion object { const val SITE = "site" }
}
