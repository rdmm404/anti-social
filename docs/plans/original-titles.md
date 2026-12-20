# What's left on original titles in lists

How the Zulu approach works is in [architecture/android.md](../architecture/android.md#original-titles-in-lists-the-zulu-approach). It works for titles, and for dates since 2026-11-11. These are the loose ends.

- **Members-only videos** have no view count and can't be played, but they're still listed (seen at the top of a channel's list, `-9Yi9Ab4k3k`). NewPipeExtractor v0.27.0 doesn't say which items are members-only. To hide them, find another way to tell: a newer extractor, the list's own badge, or a missing view count next to a duration. None is looked into. Not asked for yet.
- **Words NewPipe only knows in English**: "no views", "Streamed … ago", premieres.
- **A title can come back in Zulu** if its uploader translated into Zulu or YouTube does it itself. The list alone can't tell. The video page shows the original, and oEmbed could check. Not handled.
- **The channel's name** is asked for in Zulu too. Whether a name is ever translated isn't checked.
- **Dates:** "izolo" (yesterday) and "manje" (now) aren't read. Minutes, seconds and one week weren't seen live. Their words come from PipePipe's list only.

## The other way, if the Zulu one breaks

Look each title up through oEmbed (`youtube.com/oembed?url=…&format=json`), which returns the original in any language. One small request per video, and 8 in parallel took 0.57 seconds. Dates and counts would be left alone. It needs a cache, a cap on parallel requests and a fallback. It's also the only way to tell whether a title is the original, by comparing the two. Not built.

Measured on 2026-11-10 against Charly Sinewan's channel (`UCqZQXbQTF6VI_i5QWFaVxSQ`) and a MrBeast video: list requests (`browse`, `search`, `next`) with `hl=en-GB` or `en` came back translated, and with `hl=zu` (or `hl=es` for the Spanish channel) original. `player` `videoDetails.title` and the watch page's `<title>` and `og:title` were original in any language. No client type changed the list answer. noembed returned a stale title. The channel RSS feed is said to hold originals, but it mostly answered 404 or 500.

Sources: NewPipeExtractor `YoutubeService.java` (supported languages) and `YoutubeStreamExtractor.java` (`getName`), v0.27.0; TeamNewPipe/NewPipe issue 3089; PipePipeExtractor `YoutubeService.java`; libre-tube/LibreTube issue 7832; FreeTubeApp/FreeTube pull 10029.

Done when members-only videos no longer show in lists, or the owner decides they can.
