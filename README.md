# anti-social

A YouTube client for watching less. A server keeps a daily budget of minutes and a number of videos per sitting, and each client plays YouTube under those rules. There is no feed, no recommendations, no autoplay and no Shorts. Thumbnails are frames YouTube generates from the video, never the uploader's pick, and titles are stripped of shouting.

The clients are a Fire TV app, an Android phone app and a Chromium extension. All of them check in with one Go server while a video plays, and stop when it says so.

## Where to read next

- [docs/vision.md](docs/vision.md): why this exists and who it's for.
- [docs/architecture/](docs/architecture/overview.md): what exists today and how it works.
- [docs/roadmap.md](docs/roadmap.md): what's left, and the plans for it.
- [docs/adr/](docs/adr/): why it's built this way.
- [GLOSSARY.md](GLOSSARY.md): the terms.

## Run

Tools come from `mise.toml`: Go, dbmate and Java. `.env` holds the owner's token (`ANTI_SOCIAL_TOKEN`, made with `openssl rand -hex 32`) and is never committed.

### Server

```sh
mise run db       # Postgres 18 in Podman or Docker, on 127.0.0.1:55432
mise run test     # Go tests, against memory and Postgres
mise run server   # http://localhost:8080, settings page at /
```

The domain tests run against memory adapters, and against Postgres too when `ANTI_SOCIAL_TEST_DATABASE_URL` is set, which `mise run test` does. Without it, `go test ./...` needs no database and the Postgres halves skip.

Migrations are dbmate files in `server/db/migrations/`, and the server applies them on start. Make one with `cd server && dbmate new <name>`, apply it with `dbmate up`, then run `mise run db:schema` to refresh `server/db/schema.sql`. Once a migration has reached a shared database, fix it with a new migration instead of editing it.

| Variable | Default | Purpose |
| --- | --- | --- |
| `ANTI_SOCIAL_DATABASE_URL` | required | Postgres connection string |
| `ANTI_SOCIAL_TOKEN` | required | The first device's token, at least 32 characters. Changing it signs out whoever used the old one. Paired devices stay. |
| `ANTI_SOCIAL_ADDR` | `:8080` | Listen address |
| `TZ` | system | Zone the budget day is counted in |
| `ANTI_SOCIAL_DAY_START` | `4` | Local hour when the daily budget resets |
| `ANTI_SOCIAL_COOLING_OFF_HOURS` | `72` | Wait before a looser limit applies |
| `ANTI_SOCIAL_DAILY_MINUTES` | `120` | Starting value |
| `ANTI_SOCIAL_SESSION_GAP_MINUTES` | `20` | Starting value |

The token is the first device and signs in the settings page. Every other device pairs: it shows a code (the TV also shows a QR code) or opens `/pair?code=...` itself, and you approve it there while signed in.

### Fire TV and phone apps

Both live in `tv/`, one Gradle build. It needs JDK 21 and the Android SDK (`ANDROID_HOME`, which `mise.toml` sets).

```sh
cd tv
./gradlew :core:jvmTest :youtube:test testDebugUnitTest
./gradlew :youtube:test -Plive           # also checks extraction against YouTube itself
./gradlew :tv:assembleRelease            # the Fire TV app
./gradlew :phone:assembleRelease         # the phone app
```

Add `-PantiSocialServer=http://10.0.2.2:8080` to point a build at a local server (that address is the host, from the emulator). Debug builds can carry a token with `-PantiSocialToken=...` so a test device skips pairing, and install beside the release as "anti-social dev" (the `.dev` application ID suffix). Release builds never carry a token, because they're published.

```sh
adb connect <tv-ip>:5555
adb install -r tv/tv/build/outputs/apk/release/tv-release.apk
adb install -r tv/phone/build/outputs/apk/release/phone-release.apk
```

Local builds are signed with the machine's debug key, and Android refuses an update signed with another key, so uninstall first when switching between a local build and a release.

On first start the TV shows a pairing code and a QR code. The phone opens the approval page in a Custom Tab by itself. To open YouTube links in the phone app, add them under App info → Open by default → Add link.

### Extension

```sh
cd extension
pnpm install
ANTI_SOCIAL_SERVER_URL=http://127.0.0.1:8080 pnpm build    # writes extension/dist
pnpm check
pnpm test
```

In Chromium, open `chrome://extensions`, turn on Developer mode, choose "Load unpacked" and pick `extension/dist`. After a rebuild, press the extension's reload button. The first video or search shows "Pair this browser": press Pair and approve the code on the settings page.

## Deploy

### Server

The server runs on nautilus behind Traefik at `api.yt.nautilus.voltr.org`, on the homelab's shared Postgres (`server/docker-compose.prd.yml`).

```sh
git clone git@github.com:rdmm404/anti-social.git ~/apps/anti-social-server
cd ~/apps/anti-social-server/server
# .env holds ANTI_SOCIAL_TOKEN and ANTI_SOCIAL_DATABASE_URL, and other variables from the table above
docker compose -f docker-compose.prd.yml up -d --build
```

The name resolves to a home network address, so it's reachable from home and over Tailscale. Don't add it to a public tunnel.

### Apps

`.github/workflows/tv-release.yml` and `phone-release.yml` build on a tag: push `tv-v1.2.0` or `phone-v1.2.0` and it tests, builds, and attaches `anti-social-tv.apk` or `anti-social-phone.apk` to a GitHub release. Both sign with one keystore kept in the repo secrets `TV_KEYSTORE_BASE64` and `TV_KEYSTORE_PASSWORD` (alias `anti-social`). Every release must use that same key or the device refuses the update, so keep a copy of the keystore somewhere safe. To make one:

```sh
keytool -genkeypair -alias anti-social -keyalg RSA -keysize 2048 -validity 10000 \
  -keystore release.jks
base64 -w0 release.jks | gh secret set TV_KEYSTORE_BASE64
gh secret set TV_KEYSTORE_PASSWORD
```

To update the TV without adb, open Downloader (free on the Amazon Appstore) and enter the code `4875990`. It is an aftv.news short link to `https://github.com/rdmm404/anti-social/releases/latest/download/anti-social-tv.apk`, so it always fetches the newest stable TV release. The repo has one "latest" release for both apps, so the phone workflow never takes it. Downloader needs "Install unknown apps" allowed under Settings → My Fire TV → Developer Options.

The phone APK may be refused when opened from the browser (OxygenOS did). Install it with `adb install` over wireless debugging instead. Fire TVs on Vega OS can't sideload the TV app.

### Extension

Built per person, with their server's address, and loaded unpacked. There's no store listing yet.

## The Python server

`src/anti_social/` is the first version, a self-hosted proxy and web app. It still runs at `yt.nautilus.voltr.org` until every client has moved off it. Nothing new goes into it, and it goes in milestone 5 of the roadmap.

```sh
uv run anti-social      # http://127.0.0.1:8484, needs uv, yt-dlp and deno
uv run pytest
uv run mypy
```

It deploys from the repo root with `mkdir -p data && docker compose -f docker-compose.prd.yml up -d --build`, and keeps its own `yt-dlp` in `data/ytdlp`, updated daily. It has no login, so don't expose it. Its settings are the `ANTI_SOCIAL_HOST`, `ANTI_SOCIAL_PORT`, `ANTI_SOCIAL_DATA`, `ANTI_SOCIAL_YTDLP_WORKERS`, `ANTI_SOCIAL_YTDLP_UPDATE`, `ANTI_SOCIAL_DAY_START`, `ANTI_SOCIAL_COOLING_OFF_HOURS`, `ANTI_SOCIAL_DAILY_MINUTES` and `ANTI_SOCIAL_SESSION_GAP_MINUTES` environment variables, read in `src/anti_social/config.py`.
