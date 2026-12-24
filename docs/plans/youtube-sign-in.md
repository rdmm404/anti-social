# Signing in to YouTube and getting streams

How the phone and TV apps sign in and look up a video's streams, per ADR 0005. It's copied from SmartTube's YouTube library, [MediaServiceCore](https://github.com/yuliskov/MediaServiceCore) (MIT), which has done this for years. When YouTube breaks something, check what SmartTube changed before debugging it ourselves.

The extension doesn't use any of this: it runs in the browser's signed-in youtube.com session.

## Sign-in: the TV code flow

The flow YouTube's own TV apps use, an OAuth 2.0 device flow. It works the same on a phone, since the token is tied to the client ID, not to the device.

1. **Get the TV app's client ID and secret.** Load `https://www.youtube.com/tv` with a TV user agent, find the `base-js` script URL in it, and read `clientId:"….apps.googleusercontent.com",<x>:"<secret>"` out of that script. Read them fresh rather than hardcoding them, so a rotated ID doesn't break us. SmartTube: `app/models/AppInfo.java`, `ClientData.java`.
2. **Ask for a code.** `POST https://www.youtube.com/o/oauth2/device/code` with `client_id`, a random `device_id`, `model_name: "ytlr::"` and the scope `http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content`. The answer has a `user_code`, a `device_code` and the URL to show (google.com/device, which youtube.com/activate also reaches).
3. **Show the code.** The TV shows it on screen. The phone shows it too and opens the URL in a Custom Tab, where the owner is usually signed in to Google already.
4. **Poll for the token.** `POST https://www.youtube.com/o/oauth2/token` with the `device_code`, the client ID and secret, and `grant_type: "http://oauth.net/grant_type/device/1.0"`, every `interval` seconds, until it stops answering `authorization_pending`. The answer has an access token, which lasts about an hour, and a refresh token.
5. **Keep the refresh token** on the device with its other settings. Get a new access token with the same endpoint and `grant_type: "refresh_token"` when the old one expires.

The owner sees the device as a TV under their Google account's devices. Removing it there signs the app out.

SmartTube: `auth/V2/AuthApi.java`, `AuthApiHelper.java`.

## Streams: signed-in `/player` with client fallback

`POST https://www.youtube.com/youtubei/v1/player` as a TV client, with:

- `Authorization: Bearer <access token>`.
- `visitorData`, read from the `/tv` page, sent in `context.client` and as `X-Goog-Visitor-Id`.
- `playbackContext.contentPlaybackContext.signatureTimestamp`, read from the TV player script (its URL is `player_url` on the `/tv` page).
- The client's name, version and user agent, plus OS and device fields where the client has them.

**Clients are tried in order until one answers playable.** The list, its order and the loop come from SmartTube's `service/internal/FormatInfoWrapper.kt`, and each client's fields come from `innertube/utils/Constants.kt` and `googlecommon/common/helpers/DefaultHeaders.kt`. We copy them with SmartTube's MIT notice and resync them when a client stops working.

What the 2026-12-19 test found, from a home IP that YouTube was bot-checking:

| Client | Anonymous | Signed in |
| --- | --- | --- |
| TV (`TVHTML5` 7.x, Fire TV user agent) | "Sign in to confirm you're not a bot" | "The page needs to be reloaded": it also needs a TV PoToken from BotGuard |
| TV downgraded (`TVHTML5` 5.x) | Bot check | Same as TV |
| Samsung TV (`TVHTML5` 5.x, Tizen) | Bot check | **OK, 15 of 15**, plain stream URLs (ciphered for some videos, see below), no PoToken, no SABR |

So the Samsung TV client goes first for us. SmartTube puts the TV client first, because it also makes the TV PoToken (`app/potokennp2/TvPoTokenProvider.kt`, BotGuard in a WebView). We skip that until a client we need requires it.

**Stream URLs** usually come back plain. Some videos' formats instead carry `signatureCipher` (`s`, `sp`, `url`): every format of `vi5Og7Tca_Q` did on 2026-12-23, while other videos in the same app played. `s` is solved with the same solver and player as `n`, in the same call, and added to `url` as the `sp` parameter, as yt-dlp does (SmartTube decides the parameter name itself instead of reading `sp`). Either way the `n` parameter has to be unscrambled with YouTube's player script, or the download is refused (403, seen 2026-12-19).

**n-unscrambling is ours now (ported from SmartTube), not NewPipeExtractor's.** On 2026-12-19 NewPipeExtractor's finder (v0.27.0 and v0.27.2) matched the wrong function in YouTube's current players, and nothing upstream fixed it. SmartTube's legacy `NSigExtractor.kt` doesn't read today's players either (their string tables are XOR-indexed). SmartTube now runs yt-dlp's EJS solver, so we copy that: `youtube/src/main/resources/nsigsolver/` holds its scripts (meriyah, astring, polyfill, `yt.solver.core.js`), and `NSolver.kt` is derived from MediaServiceCore's `V8ChallengeProvider.kt`. The solver parses the TV player script (the one `/tv` names, which Samsung's URLs were made for) once, keeps the prepared player on disk (about 4 MB, in the app's cache folder), and keeps the engine loaded between videos. Resync the scripts and `NSolver.kt` from MediaServiceCore or yt-dlp/ejs when YouTube changes the player. Notices are in `tv/licenses/nsigsolver.md`.

The engine is behind `JsRuntime`, so the `youtube` module stays plain JVM. The apps give it **j2v8** (V8), in `playback`. Why: SmartTube runs the solver in it, so it's proven on the real script; QuickJS is unproven on a 2.5 MB player, and Rhino (NewPipe's) is too slow for meriyah over that much. Cost: a native library per ABI, so the apps ship only `arm64-v8a` and `armeabi-v7a` (the phone and the Fire TV). The libraries are big: 32 MB and 24 MB uncompressed, which is most of the debug APK (100 MB). The solver's unit tests run its real scripts over a saved copy of the 32ecd6ef player with node standing in for j2v8.

## What stays on NewPipeExtractor

Search, channel pages, comments and playlists. Those work anonymously today. If YouTube starts bot-checking them, they move to signed-in requests the same way.

## What it doesn't do

- **No Google account on the server.** Tokens stay on the device that signed in (ADR 0005).
- **No ReVanced-style sign-in.** That patches the official app and signs in through Play Services (GmsCore/microG) and DroidGuard attestation. We only need a token that YouTube's API accepts, and the code flow gives one directly.
- **No WebView Google sign-in.** Google blocks sign-ins in WebViews, and a web session needs PoTokens.

## Risks

- The flow is unofficial, since it borrows the TV app's client ID. If Google closes it, playback stops everywhere until SmartTube, or we, find a replacement.
- Client versions and user agents go stale every few weeks. A client that starts failing gets resynced from SmartTube, and the fallback list covers the gap meanwhile.

## Slices

Four slices, in order. Each ends with something that works on a real device, and each ships on its own: the library moves only after playback is signed in, and the server's library is deleted last, once nothing calls it. Prove each with the `verify-android` and `verify-desktop` skills where they apply, and ask the owner before tagging a release or touching the server.

### 1. Signed-in playback on the TV and the phone

Built, and in beta on both since 2026-12-23. Not tried live yet: removing the device at myaccount.google.com (unit-tested only).

- A sign-in screen in `core` and both apps: read the client ID and secret from `youtube.com/tv`, ask for a code, show it (the phone also opens the URL in a Custom Tab), poll for the token, and keep the refresh token on the device with its other settings. Refresh the access token before it expires. Android-free parts (requests, polling, token state) go in `core`, the secure storage in the apps.
- In `youtube`, our own `/player` request, signed in, with the client list copied from SmartTube's MediaServiceCore (Samsung TV first, then TV, visionOS and the rest) and its fallback loop: try each client until one answers playable. Keep SmartTube's MIT notice with the copied lists. `visitorData` and the `signatureTimestamp` come from the `/tv` page and its player script.
- `NewPipeYouTube.streams` stops calling `StreamInfo.getInfo`. It builds `Streams` from our response and still unscrambles the `n` parameter through NewPipeExtractor. Search, channels, comments and playlists stay on NewPipeExtractor.
- A client without a working YouTube session shows the sign-in screen, not the player. A token removed under the Google account's devices signs the app out.

Done when, on the home IP that YouTube is bot-checking, the TV and the phone sign in with a code and play a video that fails anonymously, with check-ins unchanged. The fallback loop has unit tests over canned responses for "first client unplayable, second plays" and "none play". The `-Plive` test plays a video signed in. Removing the device at myaccount.google.com puts the app back on the sign-in screen.

### 2. The library from YouTube, on the TV and the phone

- Read the account's subscriptions, playlists and watch history through signed-in requests as SmartTube makes them (MediaServiceCore has the calls). They sit behind `core` interfaces like the rest of what comes from YouTube, and replace the server calls in `Api`.
- Write subscribe and unsubscribe (proven live, 2026-12-24), and adding and removing a playlist's videos. Add and remove is proven on Watch later only: before building that step, check it on a playlist the owner made in YouTube.
- The apps don't create or delete playlists: that's done in YouTube itself. `playlist/create` was refused with our sign-in as TV, Samsung TV and WEB (400, tested 2026-12-23 and 24), for an unknown reason. SmartTube sends it as WEB, ignores errors and keeps a local copy, so its code is no proof that it works. Delete wasn't tested.
- The phone's playlist import goes: saving a YouTube playlist is now YouTube's own.
- History shows what the account watched. How much was watched stays in the ledger, and the settings page keeps its usage chart.
- Nothing is imported from our tables. The account's own library is the starting point.

It ships in four steps: report playback, history, subscriptions, playlists.

Done when a channel subscribed to on the phone shows on the TV and on youtube.com, and unsubscribing removes it; a playlist the owner made in YouTube lists and plays on the TV and the phone, and a video added to or removed from it on one shows on the other; and a video watched on either shows in the account's history. The apps make no call to `/api/subscriptions` or `/api/playlists`.

YouTube records nothing for a watch unless the player reports it (tested 2026-12-23): a signed-in `/player` request and the stream download leave no trace. So the apps report playback themselves, the first step of this slice ([architecture/android.md](../architecture/android.md#reporting-playback-to-youtube)). History, subscriptions and playlists are still to come.

### 3. The extension uses YouTube's own library

- Show YouTube's own Subscribe and Save again: remove their selectors from `css/hide.css`, and delete our `src/controls.ts`, `src/fromlist.ts` and `src/library.ts`.
- Home reads the signed-in account's subscriptions and playlists from YouTube, same-origin from the content script, and keeps History as the ledger's usage. How is open: YouTube's internal `browse` requests, or links to YouTube's own pages.
- A signed-out browser sees a prompt to sign in to YouTube instead of the player.

Done when subscribing in the extension shows on the phone, Save adds to the account's playlist, and none of the extension's calls go to the library routes. The four recipes in `.claude/skills/verify-desktop/features/` pass, with `library.md` rewritten for YouTube's controls.

### 4. Delete the server's library

- Remove `server/internal/library`, its routes and the subscriptions section of the settings page. Drop `subscriptions`, `playlists` and `playlist_items` in a new migration. Don't edit the old ones.
- Update `docs/architecture/` and the README.
- Do it only after the TV, the phone and the extension have shipped slices 1 to 3 and the owner has moved over, since an older client would fail on the missing routes.

Done when `go test ./...` passes without the package, the schema holds no library tables, and the three clients still work against the deployed server.
