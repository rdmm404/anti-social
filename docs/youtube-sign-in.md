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
| Samsung TV (`TVHTML5` 5.x, Tizen) | Bot check | **OK, 15 of 15**, plain stream URLs, no PoToken, no SABR |

So the Samsung TV client goes first for us. SmartTube puts the TV client first, because it also makes the TV PoToken (`app/potokennp2/TvPoTokenProvider.kt`, BotGuard in a WebView). We skip that until a client we need requires it.

**Stream URLs** come back plain, with no signature cipher. Their `n` parameter still has to be unscrambled with YouTube's player script before they download at full speed. NewPipeExtractor already does that (`YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated`), so we keep using it for this.

## What stays on NewPipeExtractor

Search, channel pages and unscrambling the `n` parameter. Those work anonymously today. If YouTube starts bot-checking them, they move to signed-in requests the same way.

## What it doesn't do

- **No Google account on the server.** Tokens stay on the device that signed in (ADR 0005).
- **No ReVanced-style sign-in.** That patches the official app and signs in through Play Services (GmsCore/microG) and DroidGuard attestation. We only need a token that YouTube's API accepts, and the code flow gives one directly.
- **No WebView Google sign-in.** Google blocks sign-ins in WebViews, and a web session needs PoTokens.

## Risks

- The flow is unofficial, since it borrows the TV app's client ID. If Google closes it, playback stops everywhere until SmartTube, or we, find a replacement.
- Client versions and user agents go stale every few weeks. A client that starts failing gets resynced from SmartTube, and the fallback list covers the gap meanwhile.
