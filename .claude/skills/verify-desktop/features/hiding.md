# Hiding

On the pages it keeps, the extension takes out what pulls you to the next video: the guide, recommendations beside a video, end screens, autoplay, Shorts shelves, ads in search, and previews on hover. Comments stay. The selectors are in `extension/css/hide.css`, one per line with what it is.

## Sub-features

- `hide-guide` no guide or mini-guide on any page.
- `hide-related` a video has no recommendations beside it. Comments are there.
- `hide-shelves` search results have no Shorts shelf and no "People also watched" shelf.
- `hide-shorts-chip` search's filter chips have no "Shorts". Only the chip's text says what it is, so `extension/src/page.ts` marks it (`data-as-shorts`); check with `[...document.querySelectorAll("yt-chip-cloud-chip-renderer")].map(c => c.innerText.trim() + (c.getClientRects().length ? "" : " (hidden)"))`. Proven 2026-11-11. It matches English only.
- `hide-autoplay` autoplay is off.
- `hide-trailer` a channel page plays nothing by itself.

## How to get to it (user POV)

- Open a search, a video, a channel.

## Driving it with scripts/verify

- **Guide.** On any kept page, `$V visible '#guide, ytd-mini-guide-renderer, #guide-button'` is `0`.
- **Related and comments.** `$V open '/watch?v=HeQX2HjkcNo'`, `$V wait-for '#movie_player'`. `$V visible '#related, ytd-watch-next-secondary-results-renderer'` is `0`. Scroll with `$V ab scroll down 1500`, then `$V wait-for 'ytd-comment-thread-renderer' 30` and `$V shot watch`.
- **Shelves.** `$V open '/results?search_query=mrbeast'`, `$V wait-for 'ytd-video-renderer'`. `$V visible 'ytd-reel-shelf-renderer, grid-shelf-view-model, ytd-search ytd-shelf-renderer, ytd-search-pyv-renderer'` is `0`, while `$V js 'document.querySelectorAll("grid-shelf-view-model, ytd-search ytd-shelf-renderer").length'` is above `0`: the shelves are in the DOM and hidden. `$V shot search`.
- **Autoplay.** On the watch page, `$V js 'document.querySelector(".ytp-autonav-toggle-button")?.getAttribute("aria-checked")'` is `"false"`.
- **Trailer.** `$V open /@veritasium`, `$V wait-for 'yt-tab-shape'`. `$V js '[...document.querySelectorAll("video")].filter(v => !v.paused).length'` is `0`. `$V shot channel`.

## Gotchas

- The end screen and the pause overlay only exist once a video has played to its end or been paused for a while, which headless Chromium doesn't do unprompted. Their selectors are unproven by this recipe.
- With recommendations hidden, `#secondary` is hidden too unless it holds a playlist, live chat or an open panel. Check a playlist video (`/watch?v=...&list=...`) still shows its list when touching that rule.
