# Titles and thumbnails

Video titles lose the shouting, emoji and hashtags. Thumbnails are replaced by the frame from the middle of the video, which the uploader can't choose. The page is recoloured and set in JetBrains Mono, like the other clients.

## Sub-features

- `brand-titles` titles in search results, on the watch page and in the tab title are cleaned.
- `brand-frames` every video thumbnail is YouTube's generated `hq2.jpg`.
- `brand-restyle` the page background is `#181825`, text is JetBrains Mono, filled buttons are purple.

## How to get to it (user POV)

- Search for something with loud titles.

## Driving it with scripts/verify

- **Titles.** `$V open '/results?search_query=INSANE+challenge+gone+wrong'`, `$V wait-for 'ytd-video-renderer'`. Then `$V js '[...document.querySelectorAll("ytd-video-renderer #video-title")].slice(0,8).map(e => e.textContent.trim() + " <= " + (e.getAttribute("aria-label") || "").slice(0,50))'`. The `aria-label` still holds YouTube's original, so each line shows the cleaned title beside the raw one. No cleaned title has `!`, an emoji, a `#tag` or a fully capitalised long word.
- **Frames.** `$V js '[...document.querySelectorAll("ytd-video-renderer ytd-thumbnail img")].filter(i => i.naturalWidth).map(i => i.naturalWidth + "x" + i.naturalHeight)'`. Every loaded one is `480x360`, the size of a generated frame. A chosen thumbnail is `720x404` or `1280x720`. `$V shot search-loud`.
- **Restyle.** `$V js 'getComputedStyle(document.querySelector("ytd-app")).backgroundColor'` is `"rgb(24, 24, 37)"`, and `$V js 'getComputedStyle(document.querySelector("ytd-video-renderer #video-title")).fontFamily'` starts with `"JetBrains Mono"`.

## Gotchas

- Thumbnails are swapped by a redirect rule in `extension/rules.json`, before the page sees them, so `img.src` still shows the original URL. Go by the image's size.
- The colours are swapped by value (`extension/src/recolour.ts`), because YouTube renames its CSS variables. A new grey that shows up as `#0f0f0f`-like patches in a screenshot needs a line in `SWAPS`.
- The title rules are a port of `cleanTitle` in `tv/core/.../Branding.kt`. Change both, and both test files.
