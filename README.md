# Celluloid

An Android app that saves videos and GIFs from the share sheet. Share a post from X, Reddit, YouTube, TikTok or almost any other site, or a plain `.mp4`/`.gif` link, and it lands in the phone's gallery under **Movies/Celluloid**. It follows the Noir Editorial design: black ground, Bodoni headlines, mono labels, one crimson accent.

## What it does

- **Share → Save.** Celluloid sits in every app's share sheet. Sharing a link queues the download at once and shows a small sheet; progress runs in a notification. Set **Ask before downloading** to get a Download button first.
- **Share a file.** A video or GIF shared from another app (a gallery, a chat) is copied into Movies/Celluloid.
- **Paste a link.** Open the app and paste a link in the field at the top.
- **Any site.** Plain file links are downloaded directly. X and Reddit posts are read by Celluloid itself (through the fxtwitter API and Reddit's JSON and v.redd.it manifests), so GIF posts are known to be GIFs. Everything else goes through a bundled [yt-dlp](https://github.com/yt-dlp/yt-dlp), which knows some 1,800 sites and updates itself once a day, with ffmpeg to merge video and audio where a site splits them. If yt-dlp does not know a site, Celluloid reads the page for an Open Graph or Twitter video tag.
- **Real GIFs.** X and Reddit serve "GIFs" as silent mp4 files. Celluloid turns those into real `.gif` files (a setting; width 320 to 800 px at 15 fps). Any saved video can also be turned into a GIF, or resized to 1080p, 720p, 480p or 360p, from its long-press sheet.
- **Sign-ins.** Since late 2026 Reddit asks visitors outside the US to sign in, and X hides some posts from visitors. Settings has a sign-in page for each, inside the app; the cookies stay on the phone and are handed to yt-dlp, which is what yt-dlp itself advises. Without a Reddit sign-in, v.redd.it links still work, because Reddit's video servers do not ask.
- **Library.** Every saved file as a 16:9 tile with its site, size and length. Tap to play, long-press to open, share, copy the link or delete. Failed downloads stay with the reason, and can be retried.
- **Settings.** Ask first, picture size cap (best, 1080p, 720p, 480p), GIF output, sign-ins, yt-dlp updates, paper grain.

Everything stays on the phone. The network traffic goes to the site a link points at, to api.fxtwitter.com for X posts, and to GitHub for yt-dlp updates.

## Sites

Direct `.mp4`, `.m4v`, `.mov`, `.webm`, `.mkv`, `.gif` and Imgur `.gifv` links work everywhere. Through yt-dlp the common ones are X (Twitter), Reddit (including v.redd.it), YouTube and YouTube Shorts, TikTok, Instagram posts and reels, Facebook, Threads, Bluesky, Mastodon, Tumblr, Pinterest, Imgur, Streamable, Gfycat, RedGifs, Vimeo, Dailymotion, Twitch clips, Kick clips, Bilibili, VK, Odysee, Rumble, Bandcamp, SoundCloud (audio) and the [full list](https://github.com/yt-dlp/yt-dlp/blob/master/supportedsites.md). Posts that need a login on other sites (private Instagram accounts, stories) are not reachable.

## Install

1. On the phone, open Settings, About phone and tap **Build number** seven times. Then turn on **USB debugging** in Developer options.
2. On a Windows computer, run `winget install Google.PlatformTools` and open a new terminal.
3. Connect the phone by USB, accept the question on its screen and run `adb install -r dist/Celluloid.apk` in this folder.

Or copy `dist/Celluloid.apk` to the phone and open it; allow installs from that app when Android asks. The APK is large (about 100 MB) because it carries a Python runtime for yt-dlp.

## Build

Only Docker is needed:

```
./build.sh                      # tests, lint and dist/Celluloid.apk
./build.sh testDebugUnitTest    # any Gradle task
```

The first build creates `signing.keystore`, which Git ignores. Keep a copy: Android only installs an update signed with the same key.

## Code

| File | Holds |
| --- | --- |
| `ShareActivity.kt` | The share target and its sheet |
| `DownloadService.kt` | The queue, the notifications |
| `Fetch.kt` | The pipeline: direct download, site readers, yt-dlp, page scraping, GIF and resize jobs, saving to MediaStore |
| `Sites.kt` | X (fxtwitter), Reddit JSON and v.redd.it DASH parsers; pure, tested |
| `FF.kt` | Runs the bundled ffmpeg: mux, GIF, resize |
| `Cookies.kt`, `LoginActivity.kt` | In-app sign-in and the cookies file for yt-dlp |
| `Links.kt` | Reading links out of shared text; pure, tested |
| `Model.kt` | Library on disk, settings, yt-dlp state |
| `Ui.kt` | Noir Editorial pieces: type, colours, button, switch, grain |
| `Screens.kt` | Library, item sheet, share sheet, settings |

Fonts: Bodoni Moda, Space Grotesk and JetBrains Mono, under the SIL Open Font License (see `licenses/`).
