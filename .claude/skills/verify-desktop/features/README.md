# anti-social desktop verification map

The maintained source for verifying what a user sees on youtube.com with the extension. Read this index, then use the matching feature file as the recipe. The extension is being built slice by slice (`docs/plan-desktop.md`). A feature marked _not built yet_ is reported as unreachable.

## Baseline preconditions

- A run started with `$V up` and `$V browser`, and `$V doctor` ending in `doctor: ready`.
- The machine needs internet: every recipe runs against the live youtube.com.

## Driving conventions

- Wait on elements with `$V wait-for`, never a fixed sleep.
- Recipes name YouTube's elements by selector. When one stops matching, YouTube changed its page: fix `extension/css/hide.css` or `extension/src/page.ts`, and the recipe.

## Proof and skip reporting

- A screenshot of the result (`$V shot`), and the page-side fact (`$V page`, `$V visible` or `$V js`).
- Name the feature ID with every artifact.
- Report an unreachable path with the command tried and the precondition that wasn't met.

## Feature entry contract

Each file has an H1, one paragraph on the user-visible behaviour, then four H2s in order: `Sub-features`, `How to get to it (user POV)`, `Driving it with scripts/verify`, `Gotchas`.

## Features

All four were proven in headless Chromium 155 on 2026-11-10.

- [Home](./home.md): youtube.com is a search box and nothing else.
- [Pages](./pages.md): which pages are kept, and where the others go. Shorts open as regular videos.
- [Hiding](./hiding.md): what's taken off the pages that are kept.
- [Titles and thumbnails](./branding.md): plain titles, frames for thumbnails, and the restyle.

_Not built yet:_ pairing, the session gate, check-ins and the budget (slice 2); subscriptions, playlists, history and usage (slice 3).
