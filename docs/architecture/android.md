# Architecture: the Android apps

`tv/` is one Gradle build with five modules and two apps: the Fire TV app and the phone app. They talk to the Go server ([server.md](server.md)) and get video from YouTube on the device (ADR 0002). They are sideloaded: the Play Store doesn't allow apps that fetch YouTube streams.

## Modules

- `core`: Kotlin Multiplatform, JVM target only for now, with no Android and no YouTube. It holds what both apps and, one day, an iOS app share.
  - `Api.kt` and `Models.kt`: the server's API over ktor, and its wire types.
  - `Watch.kt`: `WatchedStretches` (merges what the playhead covered, ignoring seeks and stalls) and `Watch` (one video's check-ins, the verdict, and the expiry on the monotonic clock).
  - `Viewing.kt`: one video's check-in loop apart from any screen. Whoever owns the player calls `tick()` twice a second and routes play and pause through it, so nothing plays without a check-in.
  - `Reporting.kt`: `PlaybackReporter`, which decides what one viewing tells the account's watch history, and when. See below.
  - `Budget.kt`: session and budget state kept fresh from the server for every screen.
  - `YouTube.kt`: the interface to everything that comes from YouTube (`search`, `channel`, `streams`, `comments`, `playlist`, `report`), with `Streams`, `Track`, `VideoDetails`, and `chooseVideoTracks`.
  - `YouTubeAuth.kt`: the YouTube sign-in (ADR 0005). `YouTubeAuth` makes the requests of the TV code flow (the client ID from youtube.com/tv, the code, polling, refresh), `YouTubeSignInFlow` runs them for the sign-in screens, and `YouTubeSession` hands out a fresh access token and goes signed-out when YouTube drops the device. `LoginStore` is where the apps keep the login.
  - `Branding.kt`: `cleanTitle` and `frameUrl`. `Links.kt`: `parseYouTubeLink` and `sharedLink`. `Linkify.kt`: links and timestamps in descriptions. `DashManifest.kt`: a DASH manifest for extracted tracks. `Format.kt`: how time and counts are worded.
- `youtube`: NewPipeExtractor v0.27.0 behind core's `YouTube` interface (`NewPipeYouTube.kt`), with an OkHttp downloader. All knowledge of how YouTube works is here, so it's fixed in one place. Search, channels, comments and playlists are NewPipeExtractor's. Streams are our own signed-in `/player` request ([plans/youtube-sign-in.md](../plans/youtube-sign-in.md)): `PlayerClients.kt` lists the clients (copied from SmartTube, MIT notice kept), `PlayerLookup.kt` tries them in order until one answers playable and reads its answer, and `PlayerRequest.kt` builds the request. `ReportRequests.kt` sends the history reports. `NSolver.kt` unscrambles the `n` parameter with yt-dlp's EJS solver (scripts in `resources/nsigsolver/`, copied from SmartTube), behind `JsRuntime`.
- `playback`: Media3, and `KeystoreLoginStore` (the YouTube login, encrypted with the Android Keystore) and `V8JsRuntime` (j2v8, the engine for `NSolver`). `ReportPlayback.kt` is the player listener that drives a `PlaybackReporter`, in both apps. `Playback.kt` builds an ExoPlayer over the DASH manifest, offers the quality choices, and detects a stale stream (403 or 410). `Watching.kt` is one open video: its player, its check-in loop, resume positions, speed and quality, with a `StateFlow` the screens read.
- `tv` (`org.voltr.antisocial.tv`, minSdk 25 for Fire OS 6) and `phone` (`org.voltr.antisocial.phone`, minSdk 31): the screens, in Compose.

## Getting a video

1. `NewPipeYouTube.streams` asks YouTube's `/player`, signed in with the device's YouTube token, as one client after another (Samsung TV, visionOS, Android VR) until one answers playable. It reads the tracks from the answer and unscrambles their `n` parameter with `NSolver` (a player is parsed once, about 9 s on the Fire TV; the last three used are kept in the cache folder, each with the timestamp `/player` is asked with, since YouTube goes back and forth between players. The engine holds one at a time, and loading another kept one takes about 1 s. A kept player that fails is thrown away and parsed again, once, and one prepared by other solver scripts than the app's isn't reused. Each lookup reads the player once, so its timestamp and its solver are never two different players'). The title, channel and description come from `/next`, which playing doesn't wait for: `Streams.fullDetails` delivers them when it answers. Live streams are refused. The stream headers are the answering client's user agent. A device that isn't signed in to YouTube shows the sign-in screen instead of the player.
   So that less is left to wait for, the apps run `YouTube.stayReady` while they're in front: it fetches the TV page and loads the player into the solver at low priority, then looks for a new player every half hour. A video asked for meanwhile waits for that same work. The engine lives on the solver's own thread and is let go after ten idle minutes.
2. `chooseVideoTracks` picks one MP4 video track per height. H.264 up to 1080p, the highest YouTube encodes it. AV1 above that, only if the device decodes it in hardware (`hasHardwareAv1`). The highest frame rate wins within a height. HDR is left out. Audio is the original-language AAC track, without dynamic range compression.
3. `dashManifest` writes a manifest over those tracks, with byte ranges from each track's `sidx` index. Media3 reads the index itself, so seeking fetches only what it lands on, and quality can switch on its own.
4. The player fetches from YouTube directly, with the headers the stream URLs were made for. Nothing it fetches is charged: check-ins report what was watched.
5. A stale stream (403 or 410) shows "Reloading usually fixes it" and the phone reloads on request.

The video page's title is `cleanTitle`d: shouting, emoji and bait tags are removed. Thumbnails are `frameUrl`: the `hq2` frame YouTube generates from the video's midpoint, never the uploader's pick.

## Check-ins and the gate

- The app checks in before a video plays, then about every 15 seconds. If the server says stop, it pauses and shows why: out of time, or no session. If the server can't be reached, playback goes on until the last expiry, then stops. A signed-out device (401) stops and goes back to pairing.
- With no session open, every tab except history shows the gate: "How many videos?" with 1 to 3, in `Ui.kt` in each app. When one opens, the page returns.
- A video that took a slot today resumes without the gate. The last video of a session plays to its end.
- Where a video was left is saved on the device (`Positions`) and resumed from there, unless a link says `t=`.

## Reporting playback to YouTube

Asking `/player` for streams records nothing: the account's watch history only has what a player reports. Both apps send two signed-in GETs to `www.youtube.com/api/stats/`, as SmartTube does, carrying `ei`, `vm` and `of` from the `/player` answer's watch-time address (`Streams.tracking`), the video's length and a `cpn` naming the viewing.

- `playback` goes once per viewing, when the video first really plays. It puts the video in history. Warm-up, lookups and videos that never play send nothing.
- `watchtime`, with `final=1`, carries the playhead: on pause, on leaving the player, at the end, and about once a minute while playing. It sets the resume point YouTube's own apps show. Alone, without an earlier `playback`, it records nothing.

A viewing is one open player: reloading a stale stream carries on with it, and leaving and opening the video again starts a new one. Reports go in order on a scope that outlives the screens, with a 10 s limit each, and a failed one is logged and dropped, `playback` included (that viewing then doesn't reach history). **YouTube answers 204 whether or not it records anything**, so only the account's history shows that it did. The reports are apart from check-ins: the budget, the ledger and the apps' own resume positions don't use them, and the apps don't read the position back from YouTube.

## The Fire TV app

Search, channels, playlists, history and the player, driven by a remote. It's landscape only.

- **Pairing:** on first start it shows a code and a QR code. Scan it with a phone signed in to the settings page, or type the code at `/pair`. The TV claims its token a few seconds after approval.
- **Player:** `tv/.../PlayerScreen.kt` still owns its ExoPlayer, `Watch`, position polling and saved positions inside a composable. It does not use `Viewing` or `Watching`. Only the phone does.
- Channels and playlists come from the server's library. Subscribing is on a channel's page. A playlist video offers "Next" at its end.
- No description, comments or likes, no playlist editing, and no links.

## The phone app

Everything the TV has, with touch and portrait.

- **Navigation:** a bottom bar for search, channels, playlists and history, a top bar with the icon, time left and the settings page (opened in a Custom Tab), and a mini-player above the bottom bar when you leave a playing video. Swiping down leaves a video, and in full screen it leaves full screen.
- **Pairing:** it shows no code. `Pairing` in `SignIn.kt` starts a pairing, opens `/pair?code=...` as a partial Custom Tab sheet (so the app stays visible and keeps polling), and claims its token. Behind a full-screen tab Android freezes the app.
- **Player:** `PlaybackController` opens one video at a time, and `PlaybackService` (a `MediaSessionService`) owns its session, so playback and check-ins go on with the screen locked and the app in the background. Picture-in-picture is on while a video plays. The phone goes full screen when turned to landscape. The service's player is wrapped (`Watching.gated`) so its notification buttons go through check-ins too. Swiping the app away closes the video and sends its last check-in.
- **Video page:** description with links and timestamps that seek, comments loaded when opened, views, likes and upload date, speed and quality pickers, and share (`https://youtu.be/<id>`). Opening a video shows what the list knew while it loads. Double taps on the outer 35% of each side seek 10 seconds.
- **Links:** the manifest handles youtube.com, m.youtube.com, music.youtube.com and youtu.be, and `text/plain` shares. `parseYouTubeLink` in core maps a link to a video (with `t=`), a playlist, a channel or a search. A Short is a video. Pasting a link into search does the same. Android 12 and later don't hand youtube.com to a sideloaded app by themselves: add the links by hand under App info → Open by default.
- **Playlists:** create, add from the player, remove an item, delete. Importing a YouTube playlist reads it on the device (`YouTube.playlist`), creates one on the server, and adds each video (`Importer` in `Playlists.kt`).
- **No settings screen.** The server's page is the one place.

## Original titles in lists (the Zulu approach)

YouTube replaces a title with a translation into the language a list is asked for in, and has no switch for the original. The owner watches Spanish-language channels whose titles came back in English. Only lists are affected: the video page's title (`videoDetails.title`) is always the original.

NewPipeExtractor v0.27.0 ignores the `Localization` given to `NewPipe.init` for YouTube, so `NewPipeYouTube` builds the search, channel, channel-tab and playlist extractors by hand, gives each `forceLocalization(Localization("zu"))`, and calls `fetchPage()` before reading. Almost nobody translates into Zulu, so the original comes back. PipePipe does the same. Later playlist pages come from the same extractor (`extractor.getPage`), not `PlaylistInfo.getMoreItems`, which would build an English one.

The price is that dates arrive in Zulu. `agoText` writes "3 weeks ago" from the parsed upload date. When NewPipe's Zulu patterns can't parse a newer one ("ezinsukwini ezingu-2 ezedlule." is 2 days ago), `zuluAgoText` reads the words with PipePipe's list of unit names. Minutes and seconds come from that list only and haven't been seen live. "izolo" (yesterday) and "manje" (now) aren't read. What's still open is in [the roadmap](../roadmap.md).

## Building and releasing

The README has the commands. Debug builds can carry a device token (`-PantiSocialToken`) so a test device skips pairing, and install beside the release as "anti-social dev", with the `.dev` application ID suffix (`-PantiSocialIdSuffix` overrides it). Release builds never carry a token. The server URL is baked in (`-PantiSocialServer`, default `https://api.yt.nautilus.voltr.org`), and cleartext is allowed only for `http://` servers.

- `.github/workflows/tv-release.yml` builds on a `tv-v*` tag and attaches `anti-social-tv.apk`. `phone-release.yml` does the same for `phone-v*` and `anti-social-phone.apk`. Both run the core, youtube and unit tests first, and sign with one keystore from the repo secrets, which must stay the same key or the device refuses the update.
- A release build can't update a debug build, because the keys differ. Uninstall first.
- The Fire TV updates through Downloader with an aftv.news short link to the latest release. See the README.
- OxygenOS refused to install the phone APK from the browser, so it went on with `adb install`.
- The `verify-android` skill (`.claude/skills/verify-android/`) drives both apps on an emulator or a device against a throwaway server.
