---
status: accepted
---

# Every client signs in to YouTube, and the library lives in the YouTube account

Every client plays YouTube signed in to the owner's YouTube account. The phone and TV sign in with the code flow YouTube's TV apps use: the app shows a code, the owner approves it at youtube.com/activate, and the app keeps the token. The extension uses the youtube.com session the browser already has. Anonymous playback is gone.

Signing in is what gets past YouTube's bot check. On 2026-12-19, from one home IP in the same minute, anonymous requests failed 4 times out of 5 with "Sign in to confirm you're not a bot", and the same videos signed in, as the Samsung TV client, worked 15 times out of 15. The check judges the IP from minute to minute, so nothing an anonymous client does fixes it. SmartTube, which signs in this way, kept working through the outage.

- **Stream lookup** moves off NewPipeExtractor to our own `/player` request in `youtube`, signed in, trying clients in order (Samsung TV, TV, visionOS, …) until one is playable. The list, its order and the fallback loop are copied from SmartTube's MediaServiceCore (MIT, notice kept), and synced from it when YouTube breaks a client. NewPipeExtractor stays for search, channels and unscrambling stream URLs. Streams are still fetched on the device, as ADR 0002 says.
- **The library is the account's.** Subscriptions and playlists are read from YouTube, and subscribing, unsubscribing, and adding and removing a playlist's videos are written to it, so subscribing on the phone shows on the TV and on youtube.com. Playlists are created and deleted in YouTube itself, not in anti-social. Our `library` package and its tables are removed. Nothing is imported: the account's own library is the starting point. A snapshot of ours was taken on 2026-12-19 and kept outside the repo.
- **History splits.** What was watched is the account's watch history, which stays on. How much was watched stays in our ledger, as before.
- **Our server never holds a Google credential.** Each client talks to YouTube with its own token or session. The server keeps the budget, sessions, check-ins, settings and devices, and ADR 0004's anonymous accounts stand: the hosted version doesn't learn who anyone is.
- **Signed out means no playback.** A client without a working YouTube session shows the sign-in screen instead of the player.

## Consequences

- The TV sign-in is unofficial: it uses the client ID that YouTube's TV web app serves, read from youtube.com/tv as SmartTube does. If Google closes it, every client stops playing until a replacement is found. We follow SmartTube rather than leading.
- A bot flag or abuse ban lands on the owner's Google account, not an IP.
- Watching shapes the account's recommendations. No client shows a feed, so this only matters in YouTube's own apps.
- The library can be changed outside anti-social, in YouTube's apps. The budget is the guardrail, not the library.
- Reverses the extension's earlier rules that nothing depends on a YouTube account and that the library is ours: YouTube's own Subscribe and Save come back. On the phone, adding and removing a playlist's videos become calls to YouTube instead of our API, and creating, deleting and importing playlists go. The steps are in `docs/plans/youtube-sign-in.md`.
- Multi-user hosting is unchanged: each user signs in to their own Google account on their own devices.

## Playlists are created and deleted in YouTube (decided 2026-12-24)

`playlist/create` was refused with our sign-in, as the TV, Samsung TV and WEB clients, with a 400 (tested 2026-12-23 and 24). The reason is unknown. SmartTube sends it as WEB, ignores errors and keeps a local copy, so its code is no proof that the request works. `playlist/delete` wasn't tested. So anti-social does neither: the apps list and play the account's playlists, and add and remove videos in them.

## Considered options

- **Anonymous, with a PoToken made by BotGuard in a WebView:** NewPipeExtractor v0.27 ignores a PoToken provider (`setPoTokenProvider` is empty), and the bot check judges the IP regardless.
- **yt-dlp on the server:** quick to adapt, but anonymous from the home IP it hits the same check, and stream URLs are tied to the IP that asked, so the server would have to relay the video.
- **Depending on MediaServiceCore whole:** not on Maven, Android-only, built on Retrofit and RxJava, and tied to SmartTube's internals. Copying its client list gets what matters.
- **Google sign-in in a WebView on the phone:** Google blocks sign-ins in WebViews, and the web client's session needs PoTokens anyway.
