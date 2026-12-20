# Idea: our own list pages in the extension

Not decided. Raised on 2026-11-10, from a project that brings back Reddit's old frontend: it serves its own UI and uses Reddit only as a data source, through a userscript that makes the API calls. Only that project's guide was read, not its code.

## The idea

On search, channel and playlist pages, fetch the data from YouTube's internal API (`/youtubei/v1/search` and `/browse`, same-origin from the content script) and draw our own lists, as `src/home.ts` already does for home. The watch page stays YouTube's, since the player and comments can't sensibly be replaced. The background worker and `src/inpage.ts` already do what that project's userscript and local server do, so nothing from its setup is needed.

Under ADR 0005 the requests are made signed in, with the browser's session.

## What it buys

- **Blocked by default.** A shelf or feed YouTube adds never appears, because only what we asked for is drawn.
- **Fewer selectors.** Titles and thumbnails come from data, so most of `css/hide.css`, `src/recolour.ts` and the title cleaning go away on those pages.
- **The same look as the phone.**

## What it costs

- Most of the restyle rewritten for those three pages.
- A different fragility. The internal API is undocumented and its response shapes change too. Untested: nothing was fetched from it.
- Lost features. Search filters, channel tabs and anything else wanted from those pages has to be rebuilt.

## Leaning

Not now. If selectors start breaking regularly, convert the search page first: it has the most to hide and the simplest data.

Done when, if it's ever built, the search page is ours, `css/hide.css` has lost its search rules, and the recipes in `.claude/skills/verify-desktop/features/` pass.
