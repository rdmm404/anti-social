# Session gate

With no session open, search, channel and playlist pages sit blurred behind a dialog: "How many videos?" and a 1-3 picker. Picking a number opens a session and the page comes back. Home, the search box, is never gated. Once the session's videos are used, or between sessions, the gate says when the next one opens; out of time, it says when the day resets. A watch page goes by its video's check-ins instead: it shows "Checking in…" until the server answers, the gate only if the server refuses, and none for the video that took a session's last slot or one kept earlier today. Our bar shows what's left: `2h left`, or `2 videos · 2h` during a session.

## Sub-features

- `gate-shown` signed in with no session, a search page shows the picker and can't be clicked through.
- `gate-home-open` home has no gate.
- `gate-open` choosing a number opens a session, the gate goes, and the meter changes from `2h left` to `2 videos · 2h`.
- `gate-session-row` the server records the session and its video count.
- `gate-kept-plays` in a 1-video session, the video plays on past its 30-second sample with no gate, while another video shows "Session over". Proven 2026-11-11.

## How to get to it (user POV)

- Open any search or video while no session is open.

## Driving it with scripts/verify

Preconditions:

- `$V browser --signed-in`. Doctor is ready.

- **Gate shown.** `$V open '/results?search_query=veritasium'`, `$V wait-for '#as-gate button'`. `$V js 'document.querySelector("#as-gate").innerText'` reads `How many videos?`, `2h left today` (the default 120 minutes) and `1`, `2`, `3`. `$V js 'document.documentElement.hasAttribute("data-as-gated")'` is `true`. `$V shot gate`.
- **Home open.** `$V open /`. `$V visible '#as-gate'` is `0`, and `$V js 'document.querySelector("#as-meter").textContent'` is `"2h left"`.
- **Open a session.** Back on the search page, `$V ab find role button click --name 2`. `$V visible '#as-gate'` becomes `0`, and `$V js 'document.querySelector("#as-meter").textContent'` is `"2 videos · 2h"`. `$V shot session-open`.
- **Session row.** `$V evidence session "select day, videos, started_at from sessions"`. One row with `videos = 2`.

- **Kept video plays on.** Start a fresh run with a 1-video session. Open `/watch?v=HeQX2HjkcNo`, start it, and poll the gate (`document.querySelector("#as-gate h1")?.textContent ?? null`) for 40 seconds: it stays `null`. `$V sql "select video_id, last_at-first_at from session_videos"` shows a span over 30 seconds. Then `$V open '/watch?v=AaZ_RSt0KP8'`: the gate reads `Checking in…`, then `Session over`. Back on the first video it's `null` again. `$V shot kept-plays-on`, `$V shot other-video-gated`.

## Gotchas

- A session gap (default 20 minutes) follows each session, so a second session in the same run is refused. Start a fresh run to retry.
- The gate is drawn by `extension/src/budget.ts` from the server's status. It also covers the cases where the budget can't be known: unpaired, server unreachable, and a watch page with no video element. Those three aren't in this recipe; the last two are unproven.
