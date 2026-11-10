---
name: verify-desktop
description: Drive the anti-social browser extension (extension/) on the real youtube.com in a throwaway Chromium, and prove a feature with screenshots plus what the page reports. Use to verify a desktop-plan slice, confirm an extension change works in the browser, or find which selector YouTube broke.
---

# Verify the desktop extension

Proof means the real user path on the live youtube.com: what's on screen, plus what the page reports. `scripts/verify` does every step; this file says which step to run and what counts as proof. The recipe for each feature is in `features/`. Read `features/README.md` before driving.

All commands run from the repo root as `V=.claude/skills/verify-desktop/scripts/verify`, then `$V <command>`.

## Launch

1. `$V up` type-checks and builds the extension, and copies it into a new run directory `.verify/desktop-<run-id>/`. It's ready when it prints `run <id>: extension built`.
2. `$V browser` starts a headless Chromium (`/usr/bin/chromium`; `VERIFY_CHROMIUM` overrides it) with only the run's extension, signed out, on youtube.com. It's ready when it prints `extension loaded`.
3. `$V doctor` must end with `doctor: ready` before you drive.

After changing extension code, run `$V up` and `$V browser` again. The browser keeps the copy it started with.

## Doctor

`$V doctor` is read-only. It checks that the run's extension is built, the browser is on youtube.com with the content script running, and YouTube is reachable. Run it first whenever anything looks off. A `NOT READY` line names what to fix.

## Drive

- `$V open <path>` goes to a youtube.com path (or a full URL) and prints `$V page`.
- `$V page` prints the path, the page title, and `page`: what the extension made of the URL (`home`, `search`, `watch`, `channel`, `playlist`, `other`). A page the extension doesn't keep never shows here, because it redirects.
- `$V wait-for '<css>' [seconds]` waits until something matching is on screen. Wait for the next page's element; YouTube renders long after the load event.
- `$V visible '<css>'` counts the matching elements on screen. `0` is the proof that something is hidden.
- `$V js '<expression>'` evaluates in the page and prints the result as JSON. It runs in the page's world, so it sees the DOM the extension changed but none of the extension's own variables.
- `$V ab <args>` runs agent-browser against the run's browser: `snapshot -i` for element refs, `click @e3`, `fill`, `press Enter`. Click and type as a user would; reach for `$V js` to read, not to act.

## Evidence

Everything lands in `.verify/desktop-<run-id>/` (gitignored; `.verify/desktop-current` points at the latest run):

- `$V shot <name>` saves `shots/<name>.png` and `shots/<name>.page.txt` (the `$V page` line).

A proof has a screenshot of the result and the page-side fact that backs it: a `$V page` line, a `$V visible` count, or a `$V js` reading. Look at every screenshot you take. A count of `0` only proves hiding when the same selector counts above `0` without the extension, so when YouTube may have renamed something, check the selector against the DOM first (`$V js 'document.querySelectorAll("...").length'`).

## Cleanup

`$V down` closes the browser. Screenshots stay in the run directory. Run it after every run, failed ones included.

## Limits

- Headless Chromium has no audio device and blocks autoplay, so a video starts paused. Start it with `$V ab press k` or by clicking the player.
- The browser is signed out, in Canada, on YouTube's dark theme. A signed-in page has more on it (notifications, the user's feed), which this harness doesn't see.
- YouTube serves different page experiments to different visitors. A selector that matches in one run can miss in the next; that's a finding, not noise.
