package com.steefyo.celluloid

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

// ----------------------------------------------------------------------------------------------- Library

@Composable
fun LibraryScreen(
    items: List<Item>, engine: Engine.State, onSettings: () -> Unit, onSave: (String) -> Unit,
    onOpen: (Item) -> Unit, onShare: (Item) -> Unit, onDelete: (Item) -> Unit, onRetry: (Item) -> Unit, onCancel: (Item) -> Unit, onCopy: (Item) -> Unit,
    onConvert: (Item, String, Int) -> Unit,
) {
    var chosen by remember { mutableStateOf<Item?>(null) }
    val active = items.filter { it.active }
    val saved = items.filter { !it.active }
    val total = saved.sumOf { it.bytes }

    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 0.dp, 20.dp, 32.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item(span = { GridItemSpan(2) }) {
                Column {
                    Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Label("Celluloid · local only", Modifier.padding(start = 2.dp))
                        IconPress("Settings", onClick = onSettings) { iconSettings(it) }
                    }
                    Corners("Reel / · ${saved.size.toString().padStart(2, '0')} files", if (total > 0) Format.bytes(total) else "")
                    Display("DOWNLOADS", 56, Modifier.padding(top = 6.dp))
                    Rule(Modifier.padding(top = 12.dp))
                    PasteRow(Modifier.padding(top = 14.dp), engine, onSave)
                }
            }
            if (active.isNotEmpty()) {
                item(span = { GridItemSpan(2) }) { Section("Active — ${active.size.toString().padStart(2, '0')}", Modifier.padding(top = 6.dp), color = Accent) }
                items(active, key = { it.id }, span = { GridItemSpan(2) }) { ActiveRow(it, onCancel = { onCancel(it) }) }
            }
            if (saved.isNotEmpty()) {
                item(span = { GridItemSpan(2) }) { Section("Saved — ${saved.size.toString().padStart(2, '0')}", Modifier.padding(top = 6.dp), trailing = "Newest first") }
                items(saved, key = { it.id }) { Tile(it, onOpen = { if (it.status == Status.Done) onOpen(it) else chosen = it }, onMore = { chosen = it }) }
            }
            if (items.isEmpty()) item(span = { GridItemSpan(2) }) { Empty() }
        }
        chosen?.let { item ->
            // The row may have changed under the sheet.
            val live = items.firstOrNull { it.id == item.id }
            if (live == null) chosen = null
            else ItemSheet(live, onDismiss = { chosen = null },
                onOpen = { onOpen(live); chosen = null }, onShare = { onShare(live); chosen = null },
                onDelete = { onDelete(live); chosen = null }, onRetry = { onRetry(live); chosen = null }, onCopy = { onCopy(live) },
                onConvert = { op, param -> onConvert(live, op, param); chosen = null })
        }
    }
}

/** The link field: hairline box, a paste shortcut, and the one bone button. */
@Composable
private fun PasteRow(modifier: Modifier, engine: Engine.State, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    fun go() { if (text.isNotBlank()) { onSave(text); text = "" } }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(48.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).fillMaxSize().border(1.dp, Hairline).background(Surface), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).padding(start = 12.dp)) {
                    if (text.isEmpty()) Small("Paste a link to a video or GIF")
                    BasicTextField(
                        text, { text = it.replace("\n", "") }, Modifier.fillMaxWidth(), singleLine = true,
                        textStyle = TextStyle(Ink, 14.sp, lineHeight = 20.sp), cursorBrush = SolidColor(Accent),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { go() }),
                    )
                }
                IconPress(if (text.isEmpty()) "Paste" else "Clear", color = Muted, onClick = {
                    if (text.isEmpty()) text = clipboard.getText()?.text.orEmpty() else text = ""
                }) { if (text.isEmpty()) iconPaste(it) else iconClose(it) }
            }
            Press("Save", Modifier.width(88.dp).fillMaxSize(), Look.Fill, enabled = text.isNotBlank(), onClick = ::go)
        }
        val note = when {
            engine.error != null -> "Site downloader failed to start: ${engine.error}"
            !engine.ready -> "Starting the site downloader…"
            else -> null
        }
        if (note != null) Meta(note, Modifier.padding(top = 8.dp), color = if (engine.error != null) Accent else Muted)
    }
}

@Composable
private fun ActiveRow(item: Item, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().border(1.dp, Hairline).padding(14.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Label(item.source + if (item.op != "save") " · ${if (item.op == "gif") "GIF" else "RESIZE"}" else "", color = Accent)
                Body(item.title.ifBlank { item.url.ifBlank { "Shared file" } }, maxLines = 2)
            }
            WGap(12.dp)
            Meta(item.detail.ifBlank { item.status.name }, color = Ink)
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(Hairline)) {
            if (item.progress >= 0f) Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(3.dp).background(Accent))
            else Box(Modifier.fillMaxWidth(0.3f).height(3.dp).background(Strong))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.End) { Press("Cancel", look = Look.Warn, height = 36.dp, onClick = onCancel) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(item: Item, onOpen: () -> Unit, onMore: () -> Unit) {
    val failed = item.status == Status.Failed
    Column(Modifier.combinedClickable(role = Role.Button, onClick = onOpen, onLongClick = onMore), Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(if (failed) AccentWash else Surface).border(1.dp, if (failed) AccentLine else Hairline)) {
            if (item.uri != null && !failed) AsyncImage(item.uri, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Canvas(Modifier.fillMaxSize().padding(14.dp)) { reelArt(if (failed) Accent else Strong) }
            if (failed) Label("Failed", Modifier.align(Alignment.TopStart).padding(8.dp), color = Accent)
            else if (item.duration > 0) Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0xD90B0A0A)).padding(5.dp, 2.dp)) { Meta(Format.seconds(item.duration), color = Ink) }
            else if (item.isGif) Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0xD90B0A0A)).padding(5.dp, 2.dp)) { Meta("GIF", color = Ink) }
        }
        Body(item.title.ifBlank { if (failed) item.detail else "Untitled" }, color = if (failed) Muted else Ink, maxLines = 2)
        Meta(listOf(item.source, if (failed) Format.day(item.added) else Format.bytes(item.bytes)).joinToString(" · "), Modifier.offset(y = (-2).dp))
    }
}

@Composable
private fun Empty() {
    Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(160.dp, 96.dp)) { reelArt(Accent) }
        Display("EMPTY", 64, Modifier.padding(top = 20.dp))
        Small("Share a video or GIF from any app to Celluloid, or paste a link above.", Modifier.padding(top = 10.dp, start = 24.dp, end = 24.dp))
        Label("X · Reddit · YouTube · TikTok · Instagram · plain MP4/GIF links", Modifier.padding(top = 18.dp))
    }
}

// ----------------------------------------------------------------------------------------------- Sheets

/** The bottom sheet shape every sheet shares: scrim, one accent rule, 20px sides. Tapping the scrim dismisses. */
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Scrim).clickable(interactionSource = NoRipple, indication = null, onClick = onDismiss), Alignment.BottomCenter) {
        Column(Modifier.fillMaxWidth().background(Ground).clickable(interactionSource = NoRipple, indication = null) {}) {
            Rule(color = Accent)
            Column(Modifier.padding(20.dp, 18.dp, 20.dp, 24.dp)) { content() }
        }
    }
}

@Composable
private fun ItemSheet(
    item: Item, onDismiss: () -> Unit, onOpen: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit, onRetry: () -> Unit, onCopy: () -> Unit,
    onConvert: (String, Int) -> Unit,
) {
    var sure by remember { mutableStateOf(false) }
    var resizing by remember { mutableStateOf(false) }
    Sheet(onDismiss) {
        Corners(item.source, if (item.status == Status.Failed) "Failed" else Format.day(item.added), rightColor = if (item.status == Status.Failed) Accent else Muted)
        Display(if (item.status == Status.Failed) "NOT SAVED" else "SAVED", 40, Modifier.padding(top = 6.dp))
        Body(item.title.ifBlank { item.url }, Modifier.padding(top = 10.dp), maxLines = 3)
        if (item.status == Status.Failed) Small(item.detail, Modifier.padding(top = 4.dp), color = Accent)
        else Meta(listOf(Format.bytes(item.bytes), item.mime ?: "", if (item.duration > 0) Format.seconds(item.duration) else "").filter { it.isNotBlank() }.joinToString(" · "), Modifier.padding(top = 6.dp))
        Gap(18.dp)
        if (item.status == Status.Failed) {
            if (item.url.isNotBlank()) Press("Try again", Modifier.fillMaxWidth(), Look.Fill, onClick = onRetry)
        } else {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Press("Open", Modifier.weight(1f), Look.Fill, onClick = onOpen)
                Press("Share", Modifier.weight(1f), Look.Outline, onClick = onShare)
            }
        }
        if (item.status == Status.Done && item.uri != null) {
            Gap(8.dp)
            if (resizing) {
                Label("Picture height", Modifier.padding(bottom = 6.dp))
                Segments(listOf(1080 to "1080p", 720 to "720p", 480 to "480p", 360 to "360p"), -1) { h -> onConvert("resize", h) }
            } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                if (!item.isGif) Press("Make GIF", Modifier.weight(1f), onClick = { onConvert("gif", 0) })
                if (!item.isGif) Press("Resize", Modifier.weight(1f), onClick = { resizing = true })
            }
        }
        Gap(8.dp)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            if (item.url.isNotBlank()) Press("Copy link", Modifier.weight(1f), onClick = onCopy)
            Press(if (sure) "Delete · for real" else if (item.status == Status.Failed) "Remove" else "Delete file", Modifier.weight(1f), Look.Warn,
                onClick = { if (sure || item.status == Status.Failed) onDelete() else sure = true })
        }
    }
}

/** What a share from another app shows: queued at once, or a Download button when the setting asks first. */
@Composable
fun ShareSheet(source: String, what: String, phase: ShareActivity.Phase, onStart: () -> Unit, onDismiss: () -> Unit, onOpenApp: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Ground.copy(alpha = 0f))) {
        Sheet(onDismiss) {
            val right = when (phase) { ShareActivity.Phase.Asking -> "Celluloid"; ShareActivity.Phase.Copying -> "Copying"; ShareActivity.Phase.Queued -> "Queued" }
            Corners(source, right, rightColor = if (phase == ShareActivity.Phase.Asking) Muted else Accent)
            Display(when (phase) { ShareActivity.Phase.Asking -> "SAVE"; ShareActivity.Phase.Copying -> "COPYING"; ShareActivity.Phase.Queued -> "SAVING" }, 48, Modifier.padding(top = 6.dp))
            Small(what, Modifier.padding(top = 8.dp), maxLines = 2)
            Gap(18.dp)
            when (phase) {
                ShareActivity.Phase.Asking -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    Press("Download", Modifier.weight(1f), Look.Fill, onClick = onStart)
                    Press("Cancel", Modifier.width(100.dp), onClick = onDismiss)
                }
                else -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    Press("Open Celluloid", Modifier.weight(1f), Look.Outline, onClick = onOpenApp)
                    Press("Done", Modifier.width(100.dp), onClick = onDismiss)
                }
            }
            Meta("Saves to Movies/Celluloid · progress in the notification", Modifier.padding(top = 14.dp))
        }
    }
}

// ----------------------------------------------------------------------------------------------- Settings

@Composable
fun SettingsScreen(
    settings: Settings, engine: Engine.State, logins: Map<Cookies.Site, Boolean>, onBack: () -> Unit, onUpdate: () -> Unit,
    onLogin: (Cookies.Site) -> Unit, onLogout: (Cookies.Site) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 32.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconPress("Back", Modifier.offset(x = (-10).dp), onClick = onBack) { iconBack(it) }
            Label("v${BuildConfig.VERSION_NAME}")
        }
        Corners("Settings", "Local only")
        Display("SETTINGS", 48, Modifier.padding(top = 6.dp))
        Gap(20.dp)

        Label("— Saving")
        Gap(6.dp)
        SettingRow("Ask before downloading") { Toggle(settings.askFirst, "Ask before downloading") { v -> Prefs.set { it.copy(askFirst = v) } } }
        Small("Off: a share saves at once. On: the sheet shows a Download button first.", Modifier.padding(top = 8.dp))
        Gap(18.dp)
        Body("Picture size", bold = true)
        Gap(8.dp)
        Segments(listOf(0 to "Best", 1080 to "1080p", 720 to "720p", 480 to "480p"), settings.maxHeight) { v -> Prefs.set { it.copy(maxHeight = v) } }
        Small("Only for sites that offer a choice. Plain file links are saved as they are.", Modifier.padding(top = 8.dp))
        Gap(18.dp)
        SettingRow("GIF posts as real .gif files") { Toggle(settings.gifAsGif, "GIF posts as real .gif files") { v -> Prefs.set { it.copy(gifAsGif = v) } } }
        Small("X and Reddit serve GIFs as silent mp4 video. On: Celluloid makes a .gif of them. Off: the mp4 is kept.", Modifier.padding(top = 8.dp))
        Gap(18.dp)
        Body("GIF width", bold = true)
        Gap(8.dp)
        Segments(listOf(320 to "320", 480 to "480", 640 to "640", 800 to "800"), settings.gifWidth) { v -> Prefs.set { it.copy(gifWidth = v) } }
        Small("Pixels across, at 15 frames a second. Wider means a far larger file.", Modifier.padding(top = 8.dp))
        Gap(24.dp)

        Label("— Sign-ins")
        Gap(6.dp)
        for (site in Cookies.Site.entries) {
            val on = logins[site] == true
            SettingRow(site.label, onClick = { onLogin(site) }) {
                Meta(if (on) "Signed in ›" else "Sign in ›", color = if (on) Accent else Muted)
            }
            if (on) { Gap(8.dp); Press("Sign out of ${site.label}", Modifier.fillMaxWidth(), Look.Warn, height = 36.dp, onClick = { onLogout(site) }); Gap(8.dp) }
        }
        Small("Reddit asks visitors outside the US to sign in, and X hides some posts from visitors. Signing in here, in a page inside the app, lets Celluloid read those posts as you. The sign-in stays on this phone.", Modifier.padding(top = 8.dp))
        Gap(24.dp)

        Label("— Site downloader")
        Gap(6.dp)
        SettingRow("yt-dlp") {
            Meta(when { engine.updating -> "Updating…"; engine.error != null -> "Failed"; !engine.ready -> "Starting…"; else -> engine.version }, color = if (engine.error != null) Accent else Muted)
        }
        Small("Reads X, Reddit, YouTube, TikTok, Instagram and some 1,800 other sites. Sites change often; update when one stops working.", Modifier.padding(top = 8.dp))
        Gap(10.dp)
        Press(if (engine.updating) "Updating…" else "Update yt-dlp", Modifier.fillMaxWidth(), Look.Outline, enabled = !engine.updating && engine.error == null, onClick = onUpdate)
        Gap(10.dp)
        SettingRow("Update by itself, once a day") { Toggle(settings.autoUpdate, "Update by itself") { v -> Prefs.set { it.copy(autoUpdate = v) } } }
        Gap(24.dp)

        Label("— Appearance")
        Gap(6.dp)
        SettingRow("Paper grain") { Toggle(settings.grain, "Paper grain") { v -> Prefs.set { it.copy(grain = v) } } }
        Gap(24.dp)

        Label("— Storage")
        Gap(6.dp)
        SettingRow("Videos") { Meta("Movies/Celluloid") }
        SettingRow("GIFs") { Meta("Pictures/Celluloid") }
        Small("Files are ordinary gallery files. Deleting one here deletes it from the phone.", Modifier.padding(top = 8.dp))
        Gap(24.dp)

        Label("— About")
        Gap(6.dp)
        Small("Celluloid keeps nothing but the list on this screen on this phone, and sends nothing anywhere except to the site a link points at. Type in Bodoni Moda, Space Grotesk and JetBrains Mono under the SIL Open Font License.")
    }
}
