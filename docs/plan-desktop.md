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
- **Chromium only**, loaded unpacked from `extension/dist`. No Firefox. From milestone 4 it's an unlisted Chrome Web Store listing (see Distribution below); a public listing waits for milestone 7.
- ~~**Signed in to YouTube or not, it works the same.**~~ Reversed by ADR 0005: the extension needs the youtube.com session, and every client is signed in.
- **Home is a search box** with subscriptions and playlists under it (slice 3). No feed.
- **Shorts play as regular videos**: a Shorts link goes to the watch page, as on the phone. Shorts shelves and the swipe feed are hidden. **Comments are shown.**
- **Unknown pages go home.** Only home, search, watch, channel and playlist pages are kept, so a feed YouTube adds later is blocked without being listed.
- **Fail closed.** From slice 2, a watch page where the extension can't find the video element is blocked, so a YouTube change can't silently turn the budget off.
- **One tab plays at a time.** Starting a video in a second tab pauses the first.
- **Pairing** is the phone's: the extension starts a pairing, opens `/pair?code=...` in a tab, and claims its token once it's approved.
- **Server calls go from the background worker**, which has host permission for the server. The server needs no CORS change.
- ~~**The library is ours** (slice 3).~~ Reversed by ADR 0005: subscriptions, playlists and watch history are the YouTube account's, and YouTube's own Subscribe and Save come back. Usage stays ours.
- **Design:** the `ui-taste` skill, with the tokens in `extension/css/tokens.css`. A consistency pass across clients comes later.
- **Embeds on other sites** are out of scope. That's a known gap.

## Open

- Since the extension runs inside the user's YouTube session, it could use their YouTube history and playlists instead of tracking our own. Phone and TV extract anonymously and can't see those, so the library would differ between devices. Decided 2026-12-19 in ADR 0005: every client signs in, and the library is the account's.
- ~~Ads~~ Decided 2026-11-11: ad time doesn't count against the budget, and ads aren't stopped.
- Drawing our own search, channel and playlist pages instead of restyling YouTube's. See below. Not decided.

## Considered: our own list pages

Raised on 2026-11-10, from a project that brings back Reddit's old frontend: it serves its own UI and uses Reddit only as a data source, through a userscript that makes the API calls. Only the guide was read, not the code.

The same idea here: on search, channel and playlist pages, fetch the data from YouTube's internal API (`/youtubei/v1/search` and `/browse`, same-origin from the content script, no account needed) and draw our own lists, as `home.ts` already does for home. The watch page stays YouTube's, since the player and comments can't sensibly be replaced. Nothing from that project's setup is needed: the background worker and `inpage.ts` already do what its userscript and local server do.

What it buys:

- **Blocked by default.** A shelf or feed YouTube adds never appears, because only what we asked for is drawn.
- **Fewer selectors.** Titles and thumbnails come from data, so most of `hide.css`, `recolour.ts` and the title cleaning go away on those pages.
- **The same look as the phone.**

What it costs:

- **Most of slice 1 rewritten** for those three pages.
- **A different fragility.** The internal API is undocumented and its response shapes change too. Untested here: nothing was fetched from it.
- **Lost features.** Search filters, channel tabs and anything else wanted from those pages has to be rebuilt.

Leaning: not now. If selectors start breaking regularly, convert the search page first: it has the most to hide and the simplest data.

## Slices

### 1. Restyle and hide, no server (built)

- Kept pages and redirects, the bare-search home, Shorts as videos.
- The guide, recommendations, end screens, autoplay, Shorts shelves, search ads and hover previews hidden. Video plays on the watch page only.
- Plain titles, generated frames for thumbnails, the recolour and JetBrains Mono.

Done when the four recipes in `.claude/skills/verify-desktop/features/` pass. They did on 2026-11-10.

### 2. The server: pairing, check-ins, the budget and sessions (built)

- The server URL is baked in at build time (`ANTI_SOCIAL_SERVER_URL`), as the Android apps bake theirs, so the extension needs no options page and no permission prompt. The device token lives in `chrome.storage.local`.
- A background service worker makes every server call, and tells the last playing tab to pause when another starts.
- Pairing as in Settled decisions.
- The session gate over every kept page except home: the 1-3 picker, when the next session opens, when the day resets. It also covers unpaired, server unreachable, and a watch page with no video element (fail closed). The meter sits in the masthead.
- Check-ins on YouTube's `<video>`: `WatchedStretches` and `Watch` ported to TypeScript with tests, reporting about every 15 seconds, pausing when the server refuses or the expiry passes.
- `verify-desktop` has a disposable server and database.

Done when the extension pairs through the settings page, starts a session, plays a video, the server logs its check-ins, and a refused check-in pauses the video. It did on 2026-11-10 (`features/pairing.md`, `session-gate.md`, `playing.md`).

Left over, for the owner to look at:

- One tab at a time, the unreachable-server gate and the no-video gate are built but unproven.
- ~~"A video that already took up a slot today shows no gate"~~ Built on 2026-11-11. A watch page's gate goes by its video's check-ins, as on the phone: the last video of a session plays to its end, and one kept earlier today resumes. With no session open it shows "Checking in…" until the server answers. Before this, a 1-video session's gate paused its video at 30 seconds (seen by the owner on the real server, session 11 of 2026-11-11).
- **Explained on 2026-11-11, closed by the owner.** The 2-second video was a free sample, so three videos in a 2-video session follow the rules; returning to earlier videos was blocked by the watch-page gate, fixed the same day. The original report: **seen by the owner on the real server on 2026-11-10.** Hopping between videos used up a session early, and going back to videos watched earlier didn't work. The rows: a session opened for 2 videos held three (`bBsNFZ1-HUs` for 2 seconds, `9eWJISlh0fw` for about 34 minutes, `OBJZw3bF0dg` for under 2 minutes, then "Session over"), and videos from two earlier sessions got new check-ins during it. To find out: whether a few seconds in a video should take a slot, why a third video got into a 2-video session, and what should happen on returning to an earlier video. The session rows were deleted afterwards so the owner could retest.
- Ad time isn't counted and ads aren't stopped, as decided (see Open).

### 3. The library: subscriptions, playlists, history and usage (built)

- Home shows subscriptions and playlists from our server under the search box. `/#playlist/<id>` is one playlist, with remove and delete. `/#history` is the last seven days' usage and what was watched, on any device.
- Subscribe on channel and watch pages and Save on watch pages are ours (`src/controls.ts`). Save marks the playlists that already hold the video. A video opened from one of our playlists offers the next one, as the phone does. YouTube's own Subscribe, Save, Download, Watch later and "..." menus are hidden.
- The channel's `UC…` ID and the video's length aren't in the DOM. `src/inpage.ts` runs in the page's world and passes them on from YouTube's own page data.

Done when a channel subscribed to in the extension shows up on the phone, and a video watched on the phone shows in the extension's history. Proven on 2026-11-10 as far as the server (`features/library.md`), and confirmed by the owner across devices on 2026-11-11.

Left over:

- ~~"Next" at the end of a playlist video, Subscribe on the watch page, Save marking playlists~~ Built 2026-11-11.
- **Importing a YouTube playlist: deferred by the owner.** They want to rework it, maybe by reading the playlist straight from the YouTube page the extension is on.

## Policy experiment (for milestone 4)

Tried on 2026-11-10 with Chromium 155 on Linux, without touching the real install: Chromium ran under `bwrap --dev-bind / / --bind <scratch dir> /etc/chromium/policies/managed`, so a scratch folder stood in for the policy folder. No root needed, and nothing to undo.

What the policy file held: `ExtensionInstallForcelist` with `<extension id>;<update URL>`, `IncognitoModeAvailability: 1`, `BrowserGuestModeEnabled: false`, `BrowserAddPersonEnabled: false`.

- **Force-install works from our own URL**, with no Web Store. It needs the extension packed as a `.crx` (`chromium --pack-extension=dist --pack-extension-key=key.pem`), and an `updates.xml` beside it naming the ID and version. The ID comes from the key, so the key has to be kept.
- **A new profile gets the extension by itself**, fetched from the update URL on first start.
- **It can't be turned off or removed.** `chrome://extensions` says "Installed by enterprise policy", the switch is disabled and Remove is gone.
- **`--incognito` opens a regular window**, with the extension running.
- **`--disable-extensions` on the command line gets around it.** So does `--disable-extensions-except`. No policy closes that. It's as deliberate as opening another browser.
- Guest windows and adding a profile were accepted by the policy but not tried by hand.

- The real folder is `/etc/chromium/policies/managed/` (Chrome: `/etc/opt/chrome/policies/managed/`) and needs root. Undoing it is deleting our one file there.

## Distribution: an unlisted Web Store listing (for milestone 4)

Decided by the owner on 2026-11-28.

**Why not self-hosted.** The experiment above ran on Linux. On macOS and Windows, Chromium only force-installs an extension from outside the Web Store when the machine is managed: enrolled in MDM on a Mac, domain-joined or in Chrome Browser Cloud Management on Windows. Microsoft documents this for Edge, which shares the Chromium policy code; not yet checked on Chrome or Helium. A personal machine isn't managed, so a self-hosted `.crx` would be ignored there.

**The decision.** Publish the extension to the Chrome Web Store as unlisted: it isn't in search or browsing, but anyone with the link, or a policy naming its ID, can install it. Store extensions force-install on unmanaged machines. It's still reviewed, each update included. The store updates it, so there's no `.crx`, `updates.xml` or signing key to host. Switching to public in milestone 7 is one setting.

**What changes:**

- **One build for everyone.** The server URL can't be baked in anymore. The installer's policy passes it through managed storage (`3rdparty.extensions.<id>`, read with `chrome.storage.managed`), untried so far. Without the installer, the extension needs a small screen to enter the server, and the host permission for it is requested at runtime.
- **The installer** sets the force-install by store ID, the server URL, and turns off incognito, guest windows and adding profiles. Per OS: a signed `.mobileconfig` on macOS (approved in System Settings, removing it undoes everything), registry policies from an `.msi` or small `.exe` on Windows, the JSON file above on Linux. A desktop app wrapping them (Tauri, say) is optional.
- **The listing** needs a developer account (a one-time fee), icon, description, screenshots and the privacy disclosures.

To check first: that Helium and Chrome on macOS ignore a self-hosted force-install on an unmanaged Mac and honour a store one.

## Working on it

- In `extension/`: `pnpm install`, `ANTI_SOCIAL_SERVER_URL=http://127.0.0.1:8080 pnpm build` (or `pnpm watch`), `pnpm check`, `pnpm test`. Develop against a local server (`mise run server`), so testing doesn't spend the owner's real budget. Rules that can be tested without a browser (routes, titles, later check-ins) get tests there.
- YouTube changes its page often and serves different versions to different visitors. Check a selector against the live DOM before trusting it, and keep each one in `hide.css` or `page.ts` with a note of what it is.
- Prove each slice's criterion with the `verify-desktop` skill. When a slice adds a feature, add or update its file in `features/`.
- Commit after each slice. Ask the owner before pushing or changing the server.
