# Playing a video

The extension measures YouTube's own player. Before a video plays, and about every 15 seconds while it does, it reports what was watched; the server charges it and answers whether to go on. A refusal pauses the video and brings the gate up, and pressing play behind the gate does nothing.

## Sub-features

- `play-checkin` a playing video checks in before its first frame and every 15 seconds after.
- `play-charged` the watched seconds land in the `watched` table, with the cleaned title and the channel.
- `play-refused` when the budget runs out mid-video, the video pauses and the gate says "No time left today".
- `play-one-tab` starting a video in a second tab pauses the first. _Built, unproven._

## How to get to it (user POV)

- With a session open, click a video.

## Driving it with scripts/verify

Preconditions:

- `$V browser --signed-in`, and a session open (`session-gate.md`).

- **Check-in.** `$V open '/watch?v=HeQX2HjkcNo'`, `$V wait-for '#movie_player video'`, `$V ab click '#movie_player video'`. Poll `$V js 'JSON.stringify({paused: document.querySelector("video").paused, t: document.querySelector("video").currentTime, ad: document.querySelector("#movie_player").classList.contains("ad-showing")})'` until `ad` is `false` and `t` climbs. `$V log` shows `POST path=/api/checkins status=200`, then another about 15 seconds later. `$V shot playing`.
- **Charged.** After 30 seconds of the video, `$V evidence watched "select video_id, title, channel, round(charged_seconds) as seconds from watched"` shows the video with about 30 seconds.
- **Refused.** Set the day's budget to one minute: `$V sql "insert into settings (account_id, key, value) select id, 'daily_minutes', 1 from accounts"`. Open a video not yet watched in this run (`$V open '/watch?v=AaZ_RSt0KP8'`), start it, and poll as above plus `gate: document.querySelector("#as-gate h1")?.textContent`. When the charged seconds reach 60 the video pauses and `gate` is `"No time left today"`. `$V shot out-of-time`. Then `$V ab press k` and check `paused` is still `true`.

## Gotchas

- Seconds already watched aren't charged twice, so replaying the start of the same video never runs the budget out. Use a second video for the refusal.
- Keep to the first 30 seconds of each video (see Limits in `SKILL.md`). With 45 seconds charged on the first video, the second one is refused after 15.
- Ad time isn't reported: while `#movie_player` has the class `ad-showing`, `extension/src/player.ts` neither measures nor pauses.
- The title comes from the page, which YouTube updates a moment after the URL. The first check-in waits up to 3 seconds for it and sends the video ID as the title if it never arrives.
