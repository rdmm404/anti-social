---
name: verify-desktop
description: Drive the anti-social browser extension (extension/) on the real youtube.com in a throwaway Chromium against a disposable Go server, and prove a feature with screenshots plus what the page and the server report. Use to verify a desktop-plan slice, confirm an extension change works in the browser, or find which selector YouTube broke.
---

# Verify the desktop extension

Proof means the real user path on the live youtube.com: what's on screen, plus what the page reports and what the server recorded. `scripts/verify` does every step; this file says which step to run and what counts as proof. The recipe for each feature is in `features/`. Read `features/README.md` before driving.

All commands run from the repo root as `V=.claude/skills/verify-desktop/scripts/verify`, then `$V <command>`.

## Launch

1. `$V up` builds the server into a new run directory `.verify/desktop-<run-id>/`, creates a fresh database `anti_social_desktop_<run-id>` in the local Postgres (`mise run db`, which it starts if needed), generates an owner token, and starts the server on `:38081` (`VERIFY_PORT` overrides this). Then it type-checks the extension and builds it twice against that server: one copy that has to pair, and one with the owner token baked in. It's ready when it prints `run <id>: server on :38081`.
2. `$V browser` starts a headless Chromium (`/usr/bin/chromium`; `VERIFY_CHROMIUM` overrides it) with only the run's extension, signed out of YouTube, on youtube.com. The extension starts unpaired. `$V browser --signed-in` loads the copy with the token, for features that aren't about pairing. It's ready when it prints `loaded`.
3. `$V doctor` must end with `doctor: ready` before you drive.

After changing extension code, start a new run (`$V down`, `$V up`, `$V browser`). The browser keeps the copy it started with.

## Doctor

`$V doctor` is read-only. It checks that the server is our process and answers, the run's database answers, the extension is built, the browser is on youtube.com with the content script running, and YouTube is reachable. Run it first whenever anything looks off. A `NOT READY` line names what to fix.

## Drive

- `$V open <path>` goes to a youtube.com path (or a full URL) and prints `$V page`.
- `$V page` prints the path, the page title, and `page`: what the extension made of the URL (`home`, `search`, `watch`, `channel`, `playlist`, `other`). A page the extension doesn't keep never shows here, because it redirects.
- `$V wait-for '<css>' [seconds]` waits until something matching is on screen. Wait for the next page's element; YouTube renders long after the load event.
- `$V visible '<css>'` counts the matching elements on screen. `0` is the proof that something is hidden.
- `$V js '<expression>'` evaluates in the page and prints the result as JSON. It runs in the page's world, so it sees the DOM the extension changed but none of the extension's own variables.
- The settings page, for pairing approval and limits, is the run's server at `$($V url)`, in the same browser. Sign in with `$V token`. That is the run's throwaway owner token, never the production one.
- `$V ab <args>` runs agent-browser against the run's browser: `snapshot -i` for element refs, `click @e3`, `fill`, `press Enter`. Click and type as a user would; reach for `$V js` to read, not to act.

## Evidence

Everything lands in `.verify/desktop-<run-id>/` (gitignored; `.verify/desktop-current` points at the latest run):

- `$V shot <name>` saves `shots/<name>.png` and `shots/<name>.page.txt` (the `$V page` line).
- `$V evidence <name> "<sql>"` runs a query against the run's database and saves it as `evidence/<name>.txt`. `$V sql "<sql>"` runs one without saving.
- `$V log [n]` prints the server log's last lines: one per request, with method, path and status.

A proof has a screenshot of the result and the fact that backs it: a `$V page` line, a `$V visible` count or a `$V js` reading for what the page shows, and a row or a request line for anything the server is meant to know. Drive as a user would: approve pairing through the settings page, and start sessions with the picker. Look at every screenshot you take. A count of `0` only proves hiding when the same selector counts above `0` without the extension, so when YouTube may have renamed something, check the selector against the DOM first (`$V js 'document.querySelectorAll("...").length'`).

## Cleanup

`$V down` closes the browser, stops the server this run started (checked by PID and command line), drops the run's database, and deletes the server binary, the token and the build that contains it. Screenshots, evidence and logs stay in the run directory. Run it after every run, failed ones included.

## Limits

- The browser is headless, with no window. `VERIFY_HEADED=1 verify browser` gives it one for the owner to look at: on Hyprland it opens on workspace 5 and never takes focus (`VERIFY_WORKSPACE` picks another). A page on a workspace nobody is looking at gets no animation frames and stalls, so don't drive a headed browser there. Launch any other headed test browser with `--class=anti-social-verify` so the same rule catches it.
- Headless Chromium blocks autoplay, so a video starts paused. Start it with `$V ab click '#movie_player video'`.
- YouTube stops serving this browser a video after about 40 seconds of it: it buffers 60 seconds, then shows "Something went wrong", with or without the extension. The cause is the debugger this harness drives the browser through: a fresh profile started by hand, with no debugging port, plays for minutes (2026-11-10). Keep each recipe within the first 30 seconds of a video, use another video for the next one, and leave longer playback to the owner's own browser.
- About one time in four, a watch page never starts in this browser with the extension loaded: only our bar and a bare player show, and `ytd-page-manager` is missing. The owner hasn't seen it in an everyday browser, and the cause isn't known (2026-11-11). Run `verify browser` again and reopen the page.
- YouTube may play an ad first. The extension neither counts nor stops ads; wait until `#movie_player` loses the class `ad-showing`.
- The browser is signed out, in Canada, on YouTube's dark theme. A signed-in page has more on it (notifications, the user's feed), which this harness doesn't see.
- YouTube serves different page experiments to different visitors. A selector that matches in one run can miss in the next; that's a finding, not noise.
