# Pages

The extension keeps five kinds of page: home, search results, a video, a channel, a playlist. Every other youtube.com page goes home, so a feed YouTube adds later is blocked without anyone listing it. A Short, a live link or an embed link opens as a regular video. The rules are `extension/src/routes.ts`, and `extension/test/routes.test.ts` covers them case by case; this recipe proves they hold in the browser.

## Sub-features

- `pages-kept` search, watch, channel and playlist pages open and are marked as such.
- `pages-blocked` feeds and the Shorts player go home.
- `pages-shorts` a Shorts URL, and a Short clicked in search results, open at `/watch`.

## How to get to it (user POV)

- Follow a link, type a URL, or click around youtube.com.

## Driving it with scripts/verify

- **Kept.** `$V open '/results?search_query=veritasium'`, `$V open '/watch?v=HeQX2HjkcNo'`, `$V open /@veritasium`, and `$V open '/playlist?list=PLkahZjV5wKe8w9GC_n2yyhx6Wj-NKzzeE'`. Each prints its own `page` and keeps its URL.
- **Blocked.** `$V open /feed/trending`, `$V open /feed/subscriptions`, `$V open /shorts`, `$V open /gaming`. Each prints `"url":"/","page":"home"`.
- **Shorts by click.** `$V open /@veritasium/shorts`, `$V wait-for 'ytd-browse a[href^="/shorts/"]'`, then `$V ab click 'ytd-browse a[href^="/shorts/"]'` and `$V wait-for '#movie_player'`. `$V page` shows `/watch?v=`. Take `$V shot short-as-video`.
- **Shorts by URL.** `$V open /shorts/<id>` with the ID from the last step prints `/watch?v=<id>`.

## Gotchas

- A typed Shorts URL is redirected by the browser before the page loads (`extension/rules.json`). A clicked one is caught by the click listener in `content.ts`. They're separate paths, so prove both.
- Search shows Shorts as single results for some visitors and only as a shelf (hidden) for others, so the click is proven from a channel's Shorts tab, which always lists them.
