# Architecture: the desktop extension

`extension/` is a Chromium extension (Manifest V3, version 0.3.0, Chrome 120 or newer) that runs on youtube.com. It's TypeScript, built with esbuild, and tested with vitest (`pnpm test`, `pnpm check`). YouTube does all the fetching, so there's no extraction to break. The price is that YouTube's page changes often and the selectors need regular fixes (ADR 0003). There's no Firefox build.

## What it restyles and hides

- **Pages kept** (`src/routes.ts`): home, search, watch, channel and playlist pages. Any other youtube.com path is sent home, so a feed YouTube adds later is blocked without being listed. YouTube's own plumbing (sign-in, redirects, account pages) is left alone.
- **Shorts** play as regular videos: `/shorts/<id>` and `/live/`, `/embed/`, `/v/` redirect to `/watch?v=<id>`, and a click on such a link is rewritten before YouTube sees it. Shorts shelves and the "Shorts" filter chip on search are hidden.
- **Hidden** (`css/hide.css`, one selector per line with a note of what it is): the guide, YouTube's top bar, recommendations beside and below a video, end screens and the autoplay switch (also turned off in `src/page.ts`), search ads and shelves of other things to watch, hover previews, the channel trailer, the Premium card and channel shop, and YouTube's own Subscribe, Save, Download, Clip, Watch later and "..." menus. Comments stay. The playlist panel and live chat stay.
- **Video plays on the watch page only.** A `play` event anywhere else is paused, so a channel trailer or preview can't play.
- **Titles** are cleaned (`src/titles.ts`), by the same rules as `cleanTitle` in `tv/core/.../Branding.kt`. Keep the two in step.
- **Thumbnails** are rewritten to the generated `hq2` frame by a declarativeNetRequest redirect (`rules.json`), so none of YouTube's uploader-chosen images load.
- **Look:** `css/tokens.css` holds the shared tokens (the same palette as the settings page), JetBrains Mono comes from the server's static files, and `src/recolour.ts` swaps YouTube's dark-theme colour variables for ours by value, so a renamed variable is picked up by itself. Our bar (`src/bar.ts`) replaces YouTube's: links to the library and history, the search box, and what's left of the budget.
- **Ads** aren't stopped, and their time isn't counted: while the player has `ad-showing`, check-ins skip the stretch.

## Home and the library

Home (`src/home.ts`) is a search box in place of YouTube's feed. Under it, the library from our server: subscriptions and playlists (the default view), one playlist (`/#playlist/<id>`, with remove and delete), and history and usage (`/#history`, the last seven days and what was watched). Searching a pasted YouTube link opens it.

The library comes from `/api/subscriptions`, `/api/playlists` and `/api/history` (`src/library.ts`), through the background worker. `src/controls.ts` draws our own Subscribe on channel and watch pages and Save on watch pages (which marks the playlists that already hold the video). A video opened from one of our playlists offers the next one under the player and when it ends (`src/fromlist.ts` remembers the playlist in the tab's session storage).

The channel's `UC…` ID and the video's length aren't in the DOM. `src/inpage.ts` runs in the page's own world and leaves them on `<html>` from YouTube's page data.

Under ADR 0005 this moves to YouTube's own Subscribe and Save, and the library code goes ([plans/youtube-sign-in.md](../plans/youtube-sign-in.md), slice 3). Importing a YouTube playlist isn't built here.

## Pairing and the server

The server's address is baked in at build time (`ANTI_SOCIAL_SERVER_URL` in `build.mjs`, which also adds it to the host permissions), so there's no options page. The device token lives in `chrome.storage.local`.

The background worker (`src/background.ts`) makes every server call, because the page can't: the server allows no other origin. It also pairs, with the phone's flow: it starts a pairing, opens `/pair?code=...` in a tab, and claims the token once approved. "Pair this browser" shows on the first video or search. A 401 clears the token and asks to pair again.

## The session gate and check-ins

- **The gate** (`src/budget.ts`, `css/gate.css`) covers search, channel and playlist pages when no session is open: the 1 to 3 picker, when the next session opens, or when the day resets. It also covers an unpaired browser and an unreachable server. The meter in our bar shows time left, and the session's videos while one is open. Home isn't gated, but it asks to pair when the browser isn't.
- **A watch page** goes by its video's check-ins, not the session, as on the phone (`holdOf` in `src/watch.ts`). The last video of a session plays to its end, and one that took a slot today resumes. With no session open it shows "Checking in…" until the server answers.
- **Check-ins** (`src/player.ts`, `src/watch.ts`, ports of `Watch` and `WatchedStretches` in `tv/core`): twice a second it reads YouTube's `<video>`, feeds the stretches to the check-in loop, and pauses the video when the server refuses or the expiry passes. It checks in before play, about every 15 seconds, and on `pagehide`.
- **Fail closed:** a watch page where the video element can't be found for a while is blocked, so a YouTube change can't turn the budget off silently.
- **One tab plays at a time.** Starting a video in a second tab makes the background worker tell the first one to pause.
- **Embeds on other sites** aren't covered. That's a known gap.

## Distribution as it stands

Built per person and loaded unpacked: `ANTI_SOCIAL_SERVER_URL=<server> pnpm build`, then `chrome://extensions` with Developer mode and "Load unpacked" on `extension/dist`. `ANTI_SOCIAL_DEVICE_TOKEN` at build time bakes in a token and skips pairing, which is for verification runs. Nothing else is built: no policy installer, no store listing, no `chrome.storage.managed`. What's planned is in [plans/desktop-distribution.md](../plans/desktop-distribution.md).

The `verify-desktop` skill (`.claude/skills/verify-desktop/`) drives it on the real youtube.com in a throwaway Chromium against a disposable server.
