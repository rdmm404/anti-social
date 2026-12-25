# Roadmap

What's left, in the order I expect to do it. What exists is in [architecture/](architecture/overview.md), and why is in [vision.md](vision.md). The order changes as I learn. Each milestone ships a thin slice that works end to end.

## Done

- **Milestone 1: the Go server and the Fire TV app.** Budget, sessions, check-ins, settings with cooling-off, devices and pairing, the settings page, Postgres. Running in the homelab.
- **Milestone 2: the phone app.** Everything the TV does, plus background playback and picture-in-picture, links and Share, the video page with description and comments, playlist editing and import. Released as `phone-v*`.
- **Milestone 3: the desktop extension.** Restyle and hide, pairing, session gate, check-ins, and the library on our server. Loaded unpacked in Chromium.

## Next: every client signs in to YouTube (ADR 0005)

YouTube bot-checks anonymous requests from the home IP, so playback fails. Signed in, it works. The phone and TV sign in with a code, the extension uses the browser's session, and the library moves to the YouTube account.

Four slices: signed-in playback on the TV and phone, the library from YouTube on the TV and phone, the extension on YouTube's own library, and deleting the server's library. The first is built and in beta, and the second has started: reporting playback, which puts what the apps play into the account's history, is in `phone-v0.2.0-beta.5` and `tv-v0.4.0-beta.2`. **Next is the second step of slice 2: showing the account's history in the apps** (then subscriptions, then playlists; the apps won't create playlists, because YouTube refuses it with our sign-in). See [plans/youtube-sign-in.md](plans/youtube-sign-in.md), which also holds what the spike found.

**Before the stable tags** (`phone-v0.2.0`, `tv-v0.4.0`), still to check on the real devices: playing a video in the TV's release build, `vi5Og7Tca_Q` on the phone, a video showing in YouTube's history with its position, and removing the device at myaccount.google.com putting the app back on its sign-in screen. The owner is trying the betas meanwhile. Then the test sign-ins (the emulators, the spike's two TVs) can be removed at myaccount.google.com, keeping the current phone and TV.

## Then: the server on Cloud Run, still one user

Right after the sign-in work. Move the server off the homelab to Cloud Run with Neon and Cloudflare in front, everything in Terraform, so nothing depends on Tailscale. It's independent of the sign-in work: under ADR 0005 the server never talks to YouTube, so its IP doesn't matter for the bot check. Done when the apps and the extension work against the public URL with Tailscale off. See milestone 6 in [plans/hosting.md](plans/hosting.md).

## Later: rethink how anti-social authenticates

I don't fully love how auth works today, even before YouTube sign-in, and ADR 0005 changes the picture: every device now signs in to Google anyway, so a new device goes through YouTube's code and then our pairing code. The whole thing needs a deeper discussion before multi-user (milestone 7). Open questions: does ADR 0004's anonymous account still make sense, could the Google account be the identity so one code does both, and what would the server have to see to verify that. Not designed yet, and nothing in the sign-in work should wait on it.

## Milestone 4: blocking, updates and SponsorBlock

Phone blocking (Open by default, an accessibility service, a setup screen), Fire TV blocking as far as Fire OS allows, an in-app updater, and SponsorBlock skips on the phone and TV. See [plans/blocking-and-sponsorblock.md](plans/blocking-and-sponsorblock.md).

The extension's part is installing it properly: an unlisted Web Store listing, an installer that sets browser policies, and SponsorBlock in the browser. See [plans/desktop-distribution.md](plans/desktop-distribution.md).

## Milestone 5: validation and cleanup

A week of daily use, a decision on short videos outside a session, and then the Python server and `src/anti_social/` go. See [plans/hosting.md](plans/hosting.md).

## Milestones 7 and 8: multi-user, shared

Account creation and recovery, the readable-history decision, self-hosting docs, and a public Web Store listing. Then sharing it. See [plans/hosting.md](plans/hosting.md).

## Smaller things, not scheduled

- **History on the phone and TV stops at 50 videos and can't be searched.** The server pages by `offset` and takes `q`, `start` and `end`, and the apps send none of them. Deferred by the owner. Slice 2 of the sign-in plan changes where history comes from, so wait for it.
- **The pairing page's wording.** `/pair` says to check the code against the device's screen, but the phone and extension show no code. Reword it. It's a server change, so ask first.
- **Members-only videos in lists, and other loose ends of the Zulu titles approach.** See [plans/original-titles.md](plans/original-titles.md).
- **Importing a YouTube playlist in the extension.** Deferred by the owner, who wants to rework it. Likely moot once the library is YouTube's.
- **Our own list pages in the extension.** Only if selectors start breaking often. See [plans/extension-list-pages.md](plans/extension-list-pages.md).
- **Moving the TV onto `Watching`.** The phone's check-in loop lives in `playback`. The TV's is still inside its player screen. Only worth doing when the TV changes anyway.
- **Design tokens in one JSON file**, generated into CSS variables and a Kotlin theme, and a short catalog of shared components (video row, channel header, budget meter, session gate) with the same wording on every client. Today the CSS and the Kotlin colours are copies.
- **Block YouTube domains in AdGuard Home**, with an exception for the server. From the old README's "Later" list.
- **A curated feed of useful videos**, in the spirit of hackertube.org. Also from that list, and not decided.

## Someday

- **Other platforms**, which is the long-term aim in [vision.md](vision.md). See [plans/other-platforms.md](plans/other-platforms.md).
- **An iOS app** on the shared `core` module. ADR 0002 keeps `core` free of Android for it.
