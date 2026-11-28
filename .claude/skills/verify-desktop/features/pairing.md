# Pairing

A browser with a freshly built extension has no token. Every page but home shows "Pair this browser". Pressing Pair opens the server's approval page in a new tab with the code filled in; once a signed-in device approves it, the extension claims its own token and the gate moves on to the session picker.

## Sub-features

- `pair-gate` an unpaired browser is gated on every page but home.
- `pair-start` Pair opens the approval page with the code, and the gate shows the same code.
- `pair-claim` after approval the extension signs in by itself.
- `pair-device-row` the server has a device row for it.

## How to get to it (user POV)

- Load the extension, open any search or video, press Pair, approve in the tab that opens.

## Driving it with scripts/verify

Preconditions:

- `$V browser` (unpaired). Doctor is ready.

- **Gate.** `$V open '/results?search_query=veritasium'`, `$V wait-for '#as-gate'`. `$V js 'document.querySelector("#as-gate h1").textContent'` is `"Pair this browser"`. `$V shot pair-gate`.
- **Start.** `$V ab click '#as-gate button'`. `$V ab tab list` shows a second tab at `/pair?code=XXXX-XXXX`, now the active one. The log shows `POST path=/api/pairings status=201`.
- **Approve.** In that tab, `$V ab snapshot -i` shows heading `Sign in` with textbox `Token`. Fill it with `$V token` (`$V ab fill @eN "$($V token)"`) and click `Sign in`. The page becomes `Pair a device` with the code prefilled. Click `Approve`. The tab's URL carries `Chromium is paired`.
- **Claim.** `$V ab tab t1`, then `$V wait-for '#as-gate'` and `$V js 'document.querySelector("#as-gate h1").textContent'` is `"How many videos?"` within a few seconds. `$V shot paired`. The log shows `POST path=/api/pairings/claim status=200` followed by `GET path=/api/status status=200`.
- **Device row.** `$V evidence pairing "select name from devices order by created_at"` lists `configured`, `Browser` (the tab that signed in) and `Chromium`.

## Gotchas

- A code is valid for 10 minutes. Approving later fails, and the gate goes back to "Pair this browser" with the server's reason.
- The YouTube tab is in the background while you approve, where Chromium slows its timers. The claim can take a few seconds after the tab comes back.
- `$V ab screenshot` times out on a tab that isn't the active one. Switch with `$V ab tab tN` first.
