package com.steefyo.celluloid

import android.content.Context
import android.webkit.CookieManager
import java.io.File

/** Sign-in cookies from the in-app browser, kept for yt-dlp (Netscape cookies.txt) and for our own requests. */
object Cookies {
    enum class Site(val label: String, val login: String, val home: String, val domains: List<String>, val marker: String) {
        Reddit("Reddit", "https://www.reddit.com/login/", "https://www.reddit.com", listOf(".reddit.com"), "reddit_session="),
        X("X", "https://x.com/i/flow/login", "https://x.com", listOf(".x.com", ".twitter.com"), "auth_token="),
    }

    fun file(context: Context) = File(context.filesDir, "cookies.txt")

    fun signedIn(site: Site): Boolean = (CookieManager.getInstance().getCookie(site.home) ?: "").contains(site.marker)

    /** The Cookie header for a request to [url], or null when the browser holds none. */
    fun header(url: String): String? = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Writes every signed-in site's cookies in the format yt-dlp reads. Returns the file, or null when there is nothing. */
    fun export(context: Context): File? {
        val lines = mutableListOf("# Netscape HTTP Cookie File", "# Written by Celluloid from the in-app sign-in")
        val expiry = System.currentTimeMillis() / 1000 + 365L * 24 * 3600
        for (site in Site.entries) {
            val raw = CookieManager.getInstance().getCookie(site.home) ?: continue
            for (domain in site.domains) for (pair in raw.split(";")) {
                val name = pair.substringBefore('=').trim()
                val value = pair.substringAfter('=', "").trim()
                if (name.isEmpty()) continue
                lines += listOf(domain, "TRUE", "/", "TRUE", expiry.toString(), name, value).joinToString("\t")
            }
        }
        val out = file(context)
        if (lines.size <= 2) { out.delete(); return null }
        out.writeText(lines.joinToString("\n") + "\n")
        return out
    }

    fun signOut(context: Context, site: Site) {
        val cm = CookieManager.getInstance()
        // CookieManager cannot remove one site's cookies; expire each one we know of instead.
        for (home in listOf(site.home) + site.domains.map { "https://www${it}" }) {
            val raw = cm.getCookie(home) ?: continue
            for (pair in raw.split(";")) {
                val name = pair.substringBefore('=').trim()
                if (name.isEmpty()) continue
                for (domain in site.domains) cm.setCookie(home, "$name=; Domain=$domain; Path=/; Max-Age=0")
                cm.setCookie(home, "$name=; Path=/; Max-Age=0")
            }
        }
        cm.flush()
        export(context)
    }
}
