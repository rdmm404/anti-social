# Home

youtube.com's home page is ours: a search box with the library under it (`library.md`), and no feed. Searching goes to YouTube's results page. Pasting a YouTube link opens what it points at.

## Sub-features

- `home-bare` the home page shows the search box and the library, and none of YouTube's page.
- `home-search` typing a query and pressing Enter opens the results.
- `home-link` pasting a video link opens the video. A Shorts link or a youtu.be link opens it as a regular video.

## How to get to it (user POV)

- Open youtube.com, or click the YouTube logo from any page.

## Driving it with scripts/verify

- **Bare.** `$V open /`, then `$V wait-for '#as-home input'` and `$V shot home`. `$V page` says `"page":"home"`. `$V visible 'ytd-app'` is `0`.
- **Search.** `$V ab fill '#as-home input' 'veritasium'`, `$V ab press Enter`, `$V wait-for 'ytd-video-renderer'`. `$V page` shows `/results?search_query=veritasium`.
- **Link.** `$V open /`, `$V ab fill '#as-home input' 'https://youtu.be/HeQX2HjkcNo?t=42'`, `$V ab press Enter`, `$V wait-for '#movie_player'`. `$V page` shows `/watch?v=HeQX2HjkcNo&t=42` (YouTube may rewrite `t=42` to `t=42s`).
- **From the logo.** On a watch page, `$V ab click 'ytd-topbar-logo-renderer a#logo'`, then `$V wait-for '#as-home input'`.

## Gotchas

- The logo changes page without loading it. The search box must still appear: that path goes through the Navigation API listener in `extension/src/content.ts`, not the first-load path.
