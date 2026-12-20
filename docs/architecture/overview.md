# Architecture: overview

What exists today and how the pieces fit. Each part has its own page: [server](server.md), [Android apps](android.md), [extension](extension.md). What's left to build is in [the roadmap](../roadmap.md). Terms are in [GLOSSARY.md](../../GLOSSARY.md), and the reasons behind the shape are in [docs/adr/](../adr/).

## The pieces

- **The Go server** (`server/`) keeps the budget, sessions, check-ins, settings, devices, and, for now, a library of subscriptions and playlists. It never touches YouTube and never sees video. It only handles small JSON requests and a settings page.
- **The Fire TV app** (`tv/tv/`) and **the phone app** (`tv/phone/`) are native Android apps. They get video from YouTube on the device with NewPipeExtractor, play it with Media3, and check in with the server. They share three Gradle modules: `core`, `youtube` and `playback`.
- **The desktop extension** (`extension/`) runs on youtube.com in Chromium. It restyles and trims the page, and checks in on YouTube's own `<video>` element.
- **The Python server** (`src/anti_social/`) is the first version. It proxied all video as HLS and charged for delivered media. It is not part of the design anymore and is only still in the repo until the last client has moved off it.

All clients are equal to the server. Each is a device with its own token.

## How watching is limited

ADR 0001 is the core idea: clients play YouTube themselves, so the server can't refuse to send video. It enforces through check-ins instead.

- **Check-in.** While a video plays, the client reports the stretches of video watched since its last check-in, about every 15 seconds (`CheckinEvery` in `server/cmd/anti-social/main.go`). The server charges them and answers with whether to go on, the remaining budget and an expiry 60 seconds ahead (`CheckinExpiry`). A client also checks in before a video starts, with nothing watched, to ask if it may play.
- **Stopping.** The client pauses when the server refuses, and when the expiry passes without an answer. The expiry is measured on the client's monotonic clock from when the check-in was sent, so a wrong wall clock can't stretch it (`tv/core/.../Watch.kt`, `extension/src/watch.ts`). A moment offline doesn't stop a video, since the last expiry still holds. Going offline or playing on two devices can overshoot by about a minute at most.
- **Budget.** Minutes of video per budget day, which resets at a set local hour (4 by default). Each second of a video is charged once per budget day: the server keeps the merged watched intervals per video and day (`server/internal/budget/intervals.go`), so replays, seeks back and a second device don't charge twice. Speed doesn't change the cost.
- **Sessions.** With no session open, a client asks how many videos you want, 1 to 3, before it lets you browse or play. A video takes a slot once it has been checked in for 30 seconds. Leaving before that is free ("a sample"), up to 3 times per session. After that a video takes a slot when it starts. When every slot is taken the session is over and browsing closes, though started videos can finish. The next session opens after a gap since the last check-in (20 minutes by default, a setting). Unused videos of a session expire after 30 minutes with no check-in. A video that took a slot today resumes without another one, and still counts against the day.
- **Settings.** Daily minutes and the session gap. A tighter value applies at once. A looser one waits out a cooling-off (72 hours by default) and can be cancelled. They're changed on the server's settings page, which the apps open in a browser tab.
- **Trust.** Charging goes by what the client reports. A client that lies can get around it. That's accepted in ADR 0001: bypassing takes deliberate effort.

## Identity

There are no logins. An account is the owner of a budget, its sessions and its settings. A device joins an account and holds its own token, of which the server keeps only a SHA-256 hash (ADR 0004).

- The first device is a token in the server's config (`ANTI_SOCIAL_TOKEN`). It signs in the settings page, which sets a cookie.
- Every other device pairs. It asks for a pairing, shows a code (8 characters from an alphabet without lookalikes, and a QR code on the TV), and a signed-in device approves it at `/pair`. The new device then claims its token once, with a secret it got with the code. Codes last 10 minutes. The phone and the extension open `/pair?code=...` themselves and show no code.
- The settings page lists devices and removes them. Removing one signs it out. The configured one can't be removed.

Only one account exists. Account creation and recovery from ADR 0004 are not built.

## How YouTube is reached today

- **Android:** NewPipeExtractor, anonymously, from the device's IP (ADR 0002). Lists (search, channels, playlists) are asked for in Zulu so titles come back as the uploader wrote them. See [android.md](android.md).
- **Desktop:** the extension runs in the browser's own YouTube page, so YouTube does the fetching.
- **Library:** subscriptions and playlists are ours, in Postgres. History is what the ledger recorded: titles per day.

ADR 0005 changes the first and the third: every client signs in to YouTube, stream lookup moves off NewPipeExtractor, and the library moves to the YouTube account. That isn't built. The plan is [plans/youtube-sign-in.md](../plans/youtube-sign-in.md).

## Where it runs

The Go server runs in the homelab (`server/docker-compose.prd.yml`) behind Traefik at `api.yt.nautilus.voltr.org`, on the shared Postgres. The Python server runs next to it at `yt.nautilus.voltr.org`. Neither is reachable from outside the home network and Tailscale. Public hosting is not set up (see [the roadmap](../roadmap.md)).

## What isn't built

These are named in the ADRs or the old plans and have no code behind them:

- SponsorBlock skipping anywhere, and SponsorBlock categories as a setting.
- Blocking YouTube on the phone and TV (Open by default setup, the accessibility service), and the in-app updater.
- The extension's policy installer.
- Account creation and recovery.
