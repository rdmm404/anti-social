# Plan: the desktop extension (milestone 3)

Milestone 3 of `docs/plan-hosted.md`, broken into slices for whoever builds it. Each slice ends with an extension that works end to end on the live youtube.com. Build them in order and commit each one when its criterion holds.

**Done when** the extension, loaded unpacked in a desktop Chromium, is paired with the Go server and does what the phone does: the budget and sessions are enforced, and subscriptions, playlists and history come from our server.

## Read first

- `docs/adr/0001`, `0003` and `0004`: the server keeps the budget, desktop is an extension on youtube.com, devices pair.
- `extension/`: `src/routes.ts` (which pages are kept), `css/hide.css` (what's hidden), `src/recolour.ts` (how the restyle survives YouTube's renames).
- `tv/core/`: `Watch.kt`, `Budget.kt` and `Api.kt` are the reference for check-ins, the budget and the API client. `tv/phone/` is the reference for pairing without a code.
- `.claude/skills/verify-desktop/`: how to prove a slice.

## Settled decisions

The owner made these calls; build to them.

- **A regular extension.** SponsorBlock and the browser-policy setup script are milestone 4. A browser without the extension gets around it, and that's accepted.
- **Chromium only**, loaded unpacked from `extension/dist`. No Firefox, and no store listing before milestone 7.
- **Signed in to YouTube or not, it works the same.** The owner isn't. Nothing depends on a YouTube account.
- **Home is a bare search box** until slice 3 puts subscriptions and playlists there.
- **Shorts play as regular videos**: a Shorts link goes to the watch page, as on the phone. Shorts shelves and the swipe feed are hidden. **Comments are shown.**
- **Unknown pages go home.** Only home, search, watch, channel and playlist pages are kept, so a feed YouTube adds later is blocked without being listed.
- **Fail closed.** From slice 2, a watch page where the extension can't find the video element is blocked, so a YouTube change can't silently turn the budget off.
- **One tab plays at a time.** Starting a video in a second tab pauses the first.
- **Pairing** is the phone's: the extension starts a pairing, opens `/pair?code=...` in a tab, and claims its token once it's approved.
- **Server calls go from the background worker**, which has host permission for the server. The server needs no CORS change.
- **The library is ours** (slice 3): subscriptions, playlists and history come from our server, and YouTube's own subscribe, save and history controls are hidden.
- **Design:** the `ui-taste` skill, with the tokens in `extension/css/tokens.css`. A consistency pass across clients comes later.
- **Embeds on other sites** are out of scope. That's a known gap.

## Open

- Since the extension runs inside the user's YouTube session, it could use their YouTube history and playlists instead of tracking our own. Phone and TV extract anonymously and can't see those, so the library would differ between devices. Not decided; slice 3 builds on our server unless the owner says otherwise.
- YouTube plays ads on its own `<video>` element before and during a video. Slice 2 has to decide whether ad time counts against the budget.

## Slices

### 1. Restyle and hide, no server (built)

- Kept pages and redirects, the bare-search home, Shorts as videos.
- The guide, recommendations, end screens, autoplay, Shorts shelves, search ads and hover previews hidden. Video plays on the watch page only.
- Plain titles, generated frames for thumbnails, the recolour and JetBrains Mono.

Done when the four recipes in `.claude/skills/verify-desktop/features/` pass. They did on 2026-11-10.

### 2. The server: pairing, check-ins, the budget and sessions

- A background service worker holding the server URL and the device token (`chrome.storage.local`), with an options page to set the server URL.
- Pairing as in Settled decisions.
- The session gate from `docs/plan-hosted.md` ("Alongside"), over every kept page except home's history once that exists: the 1-3 picker, when the next session opens, when the day resets.
- Check-ins on YouTube's `<video>`: a port of `WatchedStretches` and `Watch` to TypeScript with their tests, reporting about every 15 seconds, pausing when the server refuses or the expiry passes.
- Fail closed and one tab at a time, as in Settled decisions.
- `verify-desktop` grows a disposable server and database, as `verify-android` has.

Done when the extension pairs through the settings page, starts a session, plays a video, the server logs its check-ins, and a refused check-in pauses the video.

### 3. The library: subscriptions, playlists, history and usage

- Home shows subscriptions and playlists from our server under the search box.
- Subscribe and unsubscribe on channel pages, add to a playlist from the watch page, a history page, and the day's usage. YouTube's own controls for these are hidden.

Done when a channel subscribed to in the extension shows up on the phone, and a video watched on the phone shows in the extension's history.

## Working on it

- In `extension/`: `pnpm install`, `pnpm build` (or `pnpm watch`), `pnpm check`, `pnpm test`. Rules that can be tested without a browser (routes, titles, later check-ins) get tests there.
- YouTube changes its page often and serves different versions to different visitors. Check a selector against the live DOM before trusting it, and keep each one in `hide.css` or `page.ts` with a note of what it is.
- Prove each slice's criterion with the `verify-desktop` skill. When a slice adds a feature, add or update its file in `features/`.
- Commit after each slice. Ask the owner before pushing or changing the server.
