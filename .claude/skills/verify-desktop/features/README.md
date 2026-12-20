# anti-social desktop verification map

The maintained source for verifying what a user sees on youtube.com with the extension. Read this index, then use the matching feature file as the recipe. The extension is built (see `docs/architecture/extension.md`); what's left is in `docs/roadmap.md`. A feature marked _not built yet_ is reported as unreachable.

## Baseline preconditions

- A run started with `$V up` and `$V browser --signed-in` (plain `$V browser` for pairing), and `$V doctor` ending in `doctor: ready`.
- The run's database starts empty apart from the `configured` owner device, so no session is open: every page but home shows the session gate. Recipes that look at a page start a session first (`session-gate.md`, "Open a session").
- The machine needs internet: every recipe runs against the live youtube.com.

## Driving conventions

- Wait on elements with `$V wait-for`, never a fixed sleep.
- Recipes name YouTube's elements by selector. When one stops matching, YouTube changed its page: fix `extension/css/hide.css`, `extension/src/page.ts` or `extension/src/controls.ts`, and the recipe.

## Proof and skip reporting

- A screenshot of the result (`$V shot`), and the page-side fact (`$V page`, `$V visible` or `$V js`).
- Name the feature ID with every artifact.
- Report an unreachable path with the command tried and the precondition that wasn't met.

## Feature entry contract

Each file has an H1, one paragraph on the user-visible behaviour, then four H2s in order: `Sub-features`, `How to get to it (user POV)`, `Driving it with scripts/verify`, `Gotchas`.

## Features

Proven in headless Chromium 155 on 2026-11-10, except where a file says otherwise.

- [Home](./home.md): youtube.com is a search box over the library, with no feed.
- [Pages](./pages.md): which pages are kept, and where the others go. Shorts open as regular videos.
- [Hiding](./hiding.md): what's taken off the pages that are kept.
- [Titles and thumbnails](./branding.md): plain titles, frames for thumbnails, and the restyle.
- [Pairing](./pairing.md): a new browser signs in by having its code approved on the settings page.
- [Session gate](./session-gate.md): no session means no browsing; the 1-3 picker opens one.
- [Playing a video](./playing.md): check-ins charged to the budget, and the stop when it runs out.
- [Library](./library.md): subscriptions, playlists, history and usage from our server, and our Subscribe and Save in place of YouTube's.
