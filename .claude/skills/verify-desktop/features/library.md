# Library

Subscriptions, playlists and history live on our server, not in a YouTube account. Home lists subscriptions and playlists under the search box, and has a History view with the last seven days' usage and every video watched on any device. Channel and watch pages have our Subscribe button, and a watch page our Save button, which marks the playlists already holding the video. A video opened from one of our playlists offers the next one, under the title and over the player when it ends; YouTube's own Subscribe, Save, Download, Watch later and "..." menus are hidden.

## Sub-features

- `library-subscribe` Subscribe on a channel page stores the channel by its `UC…` ID, and the button turns to `Subscribed`. Clicking again unsubscribes.
- `library-home` home lists subscriptions (each links to the channel's videos) and playlists with their counts.
- `library-save` Save on a watch page opens a dialog: pick a playlist, or name a new one. The item is stored with title, channel and duration.
- `library-save-marks` the dialog shows `Saved` on playlists that hold the video; clicking one removes it (`Removed from <name>`). Proven 2026-11-11.
- `library-subscribe-watch` Subscribe sits beside the channel's name under a video, the same height as Like and Save (40 px). Proven 2026-11-11.
- `library-next` a video opened from `/#playlist/<id>` shows `Next in <playlist>` under its title row and, once it ends, `That was the video.` with a Next button over the player. A video opened any other way shows neither. Proven 2026-11-11.
- `library-playlist` `/#playlist/<id>` lists a playlist's videos, removes one, and deletes the playlist after a second click.
- `library-history` `/#history` shows a bar per budget day and the videos watched, including ones another device reported.
- `library-own-controls-hidden` YouTube's Subscribe, Save and "..." are not on screen.
- `library-pair-from-home` in an unpaired browser, home shows `Pair this browser` in place of the library.

## How to get to it (user POV)

- Open youtube.com for the library. `Library`, `History` and `Settings` are in the bar at the top; Settings opens the server's page.
- Open a channel to subscribe, or a video to save it.

## Driving it with scripts/verify

Preconditions:

- `$V browser --signed-in`, and a session open (`session-gate.md`), since channel and watch pages are gated.

- **Subscribe.** `$V open /@veritasium`, `$V wait-for '#as-subscribe' 40`. `$V js 'document.documentElement.dataset.asChannel'` carries `UCHnyfMqiRRG1u-2MsSQLbXA`. `$V js 'document.querySelector("#as-subscribe").click()'`; the text becomes `Subscribed`. `$V evidence subscription "select channel_id, name from subscriptions"` has the row. `$V shot subscribed`.
- **Own controls hidden.** On that page `$V visible 'yt-page-header-view-model yt-flexible-actions-view-model'` is `0`. On a watch page, `$V visible 'ytd-watch-metadata #subscribe-button'` and `$V visible 'ytd-watch-metadata #flexible-item-buttons'` are `0`.
- **Save.** `$V open '/watch?v=HeQX2HjkcNo'`, `$V wait-for '#as-save' 40`, `$V js 'document.querySelector("#as-save").click()'`, `$V wait-for '#as-dialog input'`, `$V ab fill '#as-dialog input' 'Maths'`, `$V ab press Enter`. `$V js 'document.querySelector("#as-note").textContent'` is `"Saved to Maths"`. `$V evidence saved "select p.name, i.video_id, i.title, i.channel, i.duration from playlists p join playlist_items i on i.playlist_id = p.id"` shows the video with duration `2039`.
- **Save marks.** With the video saved, open the dialog again: `$V js '[...document.querySelectorAll("#as-dialog .as-choice")].map(b => b.innerText)'` reads `Saved` for that playlist. `$V ab click '#as-dialog .as-choice[aria-pressed="true"]'` (not `find text`, which hits the Next line behind the dialog); the note reads `Removed from Maths` and the row is gone.
- **Subscribe under a video.** On a watch page, `$V wait-for 'ytd-watch-metadata #as-subscribe' 60`, click it, and the `subscriptions` row appears. `getBoundingClientRect().height` of `#as-subscribe`, `#as-save` and `ytd-watch-metadata like-button-view-model button` is `40` each.
- **Next.** Make a playlist through the API with `jNQXAC9IVRw` (19 seconds) first and any video second. From `/#playlist/<id>`, `$V ab click '#as-home .as-videos li:first-child a.as-title'`. `$V js 'document.querySelector("#as-next").innerText'` names the playlist and the second video. Start the video and let it end: `#as-end` reads `That was the video.` `$V shot end-panel`. `$V ab click '#as-end a'` opens the second video, which, being last, shows no `#as-next`.
- **Home.** `$V open /`, `$V wait-for '#as-home .as-list'`. `$V js 'document.querySelector("#as-home .as-columns").innerText'` lists `Veritasium` and `Maths`, `1 video`. `$V shot library`.
- **Playlist.** `$V open '/#playlist/1'`, `$V wait-for '#as-home .as-video'`, `$V shot playlist`. `$V ab find role button click --name Remove` leaves `0 videos`. `Delete playlist`, then `Delete it for good?`, returns to `/` and `select count(*) from playlists` is `0`.
- **History.** Play a video for 30 seconds (`playing.md`). Report another device's watching with the run's token: `curl -X POST "$($V url)/api/checkins" -H "Authorization: Bearer $($V token)" -H 'Content-Type: application/json' -d '{"video_id":"AaZ_RSt0KP8","title":"Watched elsewhere","channel":"Somewhere","watched":[[0,20]]}'`. `$V open '/#history'`, `$V wait-for '#as-home .as-video'`: the Watched list has both, and Today's bar reads `1m of 2h`. `$V shot history`.
- **Pair from home.** `$V browser` (unpaired), `$V open /`: the view reads `Pair this browser`. Pair as in `pairing.md`, pressing home's Pair button; back on `t1` the library appears.

## Gotchas

- The channel's ID and the video's details come from YouTube's own page data, through `extension/src/inpage.ts`, which runs in the page's world and writes them on `<html>` when YouTube fires `yt-navigate-finish`. In a headless run that event can take 20 seconds or more, and Subscribe isn't drawn before it. Wait longer before calling it broken.
- Phone and TV weren't part of this proof. The extension stores the same `UC…` IDs they do, in the same tables.
- Which playlist a video came from is kept in the tab's `sessionStorage` (`as-from-list`), for that one video. A new tab, or the same video opened from search, has no Next.
- Re-saving a video puts it at the end of the playlist, so the order changes.
- Use a video under 30 seconds for the end panel: this browser gets "Something went wrong" after about a minute of a video, and seeking a stalled player fails.
- A link from home loads its page in full. That's why the first page after home is slower than moving between YouTube's own pages.
