# Architecture: the Go server

`server/` is a Go module (`github.com/rdmm404/anti-social/server`) over Postgres. It keeps what has to be the same on every device: the budget, sessions, check-ins, settings, devices, and for now the library. It never contacts YouTube. For the rules it enforces, see [overview.md](overview.md#how-watching-is-limited).

## Packages

Each domain is a package holding its rules and the interface for its storage, with adapters below it. Adapters import the domain and the domain imports none of them, so the rules never see SQL or HTTP.

- `internal/budget`: budget days, sessions, samples and slots, check-ins and charging, settings with cooling-off, history. `service.go` holds the rules, `intervals.go` the merging that charges each second once, `settings.go` the limits and cooling-off, `budget.go` the types and constants (`MaxSessionVideos`, `SamplesPerSession`, `SampleDuration`, `SessionIdle`). Every operation runs with the account's records held (`Repository.Within`), so two devices checking in at once see each other's charges.
- `internal/accounts`: devices, token hashes and pairing. `EnsureOwner` makes the one account and its configured device from `ANTI_SOCIAL_TOKEN` at start.
- `internal/library`: subscriptions and playlists. ADR 0005 removes it ([plans/youtube-sign-in.md](../plans/youtube-sign-in.md), slice 4).
- `<domain>/postgres`: storage in Postgres, raw pgx queries returning the domain's types.
- `<domain>/memory`: the same storage in memory, for tests.
- `<domain>/api`: the domain's JSON API: wire types, handlers, and the mapping to and from domain types.
- `internal/apperr`: the one error type for what a client did or asked: `invalid` (400), `refused` (409), `not_found` (404), `unauthorized` (401). Its message is safe to show. Any other error is logged and answered with a bare 500.
- `internal/httpapi`: what every API shares: reading JSON (64 KiB cap), writing answers and errors, finding the token (a `Bearer` header, or the `anti_social_token` cookie), request logging.
- `internal/web`: the settings page, with `html/template` templates and static files embedded.
- `internal/config`: reads the environment. `internal/text` clips text clients send. `internal/testdb` makes a fresh migrated database per test.
- `cmd/anti-social/main.go`: the only place that wires everything together.

There is no CORS: browsers don't call the API from a page. The extension calls it from its background worker, which has host permission for the server.

## API

All JSON, under `/api`. Everything needs a device token except pairing.

- Pairing: `POST /api/pairings` (a device name in, `code`, `secret`, `expires_at`, `poll_every` out), `POST /api/pairings/claim` (the secret in, `waiting` or `paired` with the token out; an expired pairing is a 404).
- Budget: `GET /api/status`, `POST /api/session` (`videos`: 1 to 3), `POST /api/checkins` (video id, title, channel and the watched `[start, end]` stretches in; `allowed`, `reason` (`out_of_time` or `no_session`), `expires_at` and the status out). A refused check-in is a normal 200 with `allowed: false`. Status carries the state (`open`, `choose`, `gap`, `no_time`), seconds used and left, when the day resets, the session's videos and samples left, when the next session opens, and how often to check in.
- Settings: `GET` and `POST /api/settings`, `DELETE /api/settings/pending/{id}`. Two settings: `daily_minutes` and `session_gap_minutes`, each 0 to 1440.
- History: `GET /api/history` (the last seven days' totals and today's videos), `GET /api/history/videos` (watched videos, 50 a page, with `offset`, `q`, `start` and `end`).
- Library: `/api/subscriptions` (list, add, `DELETE .../{channel}`) and `/api/playlists` (list, create, get, delete, add item, `DELETE .../items/{video}`).

`GET /healthz` answers `ok` with no token.

## The settings page

Plain HTML forms on the same server, not an app. It's for the owner, from any browser, and the apps open it in a Custom Tab.

- `/` shows time left today, the daily limit and session gap with a form to change them, changes waiting out cooling-off with a cancel button, the last days' usage, the devices with a remove button, and the subscriptions.
- `/sign-in` takes the configured token. The browser becomes a device of its own, with its token in a cookie (`HttpOnly`, `Secure` over HTTPS, `SameSite=Lax`, 400 days). Signing out revokes it. `Lax` matters: the phone app opens the page from outside the browser, and Chrome keeps a `Strict` cookie back, so it asked to sign in each time.
- `/pair?code=...` is where a signed-in device approves a pairing. The page asks to check the code against the device's screen, though the phone and extension show none.
- Forms are guarded with `http.NewCrossOriginProtection`.

## Data

Postgres 18, migrations in `server/db/migrations/` (dbmate files embedded in the binary and applied on start). `server/db/schema.sql` is the dump of the result.

- `accounts`, `devices` (token hash, name, `configured`), `pairings` (code, secret hash, expiry, approving account).
- `settings` and `pending_changes` (a looser value and the time it applies).
- `sessions` (day, videos chosen, start), `session_videos` (first and last check-in per video in a session).
- `watched`: per account, day and video, the merged intervals as JSON, seconds charged, title, channel and last check-in. This is both the charge dedupe and the History tab.
- `subscriptions`, `playlists`, `playlist_items`: the library.

`watched.video_id` and the titles are stored readable. ADR 0004 said the server would hold only hashed video IDs for the dedupe and no readable history. That doesn't hold today, and the hosted version has to decide ([roadmap](../roadmap.md)).

## Running and testing

Tools come from `mise.toml`: Go 1.27.3, dbmate and Java. The mise tasks are `db` (Postgres 18 in Podman or Docker on `127.0.0.1:55432`), `server` (on `:8080`), `test` (`go vet` and `go test`), and `db:schema`.

Domain tests run against the memory adapters, and against Postgres too when `ANTI_SOCIAL_TEST_DATABASE_URL` is set, so the two can't drift apart. The README has the commands and the environment variables.

## Deploy shape

`server/Dockerfile` builds a static binary into Alpine with `tzdata` (for the budget day's zone) and `ca-certificates` (for a TLS database), as a non-root user, with a `/healthz` check. `server/docker-compose.prd.yml` runs it on nautilus as `svc-anti-social-server`, on the homelab's shared Postgres network and behind Traefik at `api.yt.nautilus.voltr.org`, with `server/.env` holding the token and database URL.

## The Python server

`src/anti_social/` is the first version, kept running until every client has moved: the web app and the proxy. `ledger.py` and `tests/test_core.py` were the spec for the Go budget code. Nothing new goes into it. Its root `Dockerfile` and `docker-compose.prd.yml` serve `yt.nautilus.voltr.org`. Deleting it is the last step of milestone 5 in [the roadmap](../roadmap.md).
