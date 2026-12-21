---
name: verify-android
description: Drive the anti-social Android apps (Fire TV in tv/tv, phone in tv/phone) on an emulator or a real device against a disposable Go server, and prove a feature with screenshots plus server-side rows. Use to verify a phone-plan slice, confirm a TV or phone change works on a device, or reproduce a bug in the app.
---

# Verify the Android apps

Proof means the real user path on a device: what's on screen, plus what the server recorded. The phone and the TV share their screens and the server, so one harness drives both. `scripts/verify` does every step; this file says which step to run and what counts as proof. The recipe for each feature is in `features/`. Read `features/README.md` before driving.

All commands run from the repo root as `V=.claude/skills/verify-android/scripts/verify`, then `$V <command>`.

## Launch

1. `$V up` builds the server into a new run directory `.verify/<run-id>/`, creates a fresh database `anti_social_verify_<run-id>` in the local Postgres (`mise run db`, which it starts if needed), generates an owner token, and starts the server on `:38080` (`VERIFY_PORT` overrides this). Migrations apply on start. It's ready when it prints `run <id>: server on :38080`.
2. Choose a device:
   - `$V device emulator` starts the `firetv-sim` AVD (Android 11, the TV app) read-only and headless on `emulator-5580`. It's ready once it prints `device emulator-5580`, which waits for Wi-Fi to reach the server. Booting takes about a minute.
   - `$V device phone-emulator` does the same with the `phone-sim` AVD (a Pixel 6 on Android 16, Google APIs x86_64) on `emulator-5582`, for the phone app. The phone app needs Android 12 or later, so it can't install on `firetv-sim`. Booting takes about 40 s. If the AVD is missing, create it with `~/Android/Sdk/cmdline-tools/bootstrap/bin/sdkmanager "system-images;android-36;google_apis;x86_64"` and then `avdmanager create avd -n phone-sim -k "system-images;android-36;google_apis;x86_64" -d pixel_6` (same directory). After that, set `hw.ramSize=4096M` and `disk.dataPartition.size=6G` in `~/.android/avd/phone-sim.avd/config.ini`.
   - `$V device tv 192.168.2.56:5555` or `$V device phone <ip:port>` for a real device. See Real devices below first.
3. `$V install tv` (or `phone`) builds a debug APK pointed at this run's server, installs it over the last one (`adb install -r`), and launches it. Debug builds are their own app ("anti-social dev", `org.voltr.antisocial.tv.dev` / `.phone.dev`), so the released app is never touched. `$V install tv --signed-in` bakes the run's owner token in, for features that aren't about pairing.
   The app's data survives a reinstall, including the YouTube sign-in. A server token saved by an earlier run wins over the baked-in one; the app drops it when the new server refuses it, so restart the app once. `--clean` uninstalls first and starts unpaired and signed out of YouTube: only use it when a feature needs that, since signing back in to YouTube takes the owner.
4. `$V doctor` must end with `doctor: ready` before you drive.

## Doctor

`$V doctor` is read-only. It checks that the server is our process, `/healthz` answers, port 38080 belongs to our server, the run's database answers, the device is online, and the app is installed. Run it first whenever anything looks off. A `NOT READY` line names what to fix. Drive only an instance that this run's `up` started.

## Drive

- `$V ui` lists every on-screen node with text or a description, as `text|description|x y` (the node's centre). Compose screens expose their text here, so text is the stable handle.
- `$V wait-text '<regex>' [seconds]` waits for a node whose text matches (case-sensitive, ERE) and prints it. The script already anchors the pattern to the start of the text, so a `^` of your own never matches. Wait for the next screen's text rather than sleeping.
- `$V tap-text '<regex>'` waits for the text, then taps its centre. This is the phone's user path.
- `$V focused` prints the focused node's text, which is where the TV's cursor is.
- `$V keys DPAD_DOWN DPAD_CENTER ...` sends key events in one call. This is the TV's user path, since the TV has a remote and no touch. On the real Fire TV each `input keyevent` call costs about 5 s, so batch keys.
- `$V type 'some text'` types into the focused field.
- `$V adb <args>` runs adb against the run's device.
- The settings page, for pairing approval and limits, is the run's server at `$($V url)`, driven with agent-browser. Under the current Node it needs `mise exec node@26.7.0 -- agent-browser` and its own session (`export AGENT_BROWSER_SESSION=verify-android`). Sign in with `$V token`. That is the run's throwaway owner token, never the production one.

## Evidence

Everything lands in `.verify/<run-id>/` (gitignored; `.verify/current` points at the latest run):

- `$V shot <name>` saves `shots/<name>.png` and the matching `shots/<name>.ui.txt` dump.
- `$V evidence <name> "<sql>"` runs a query against the run's database and saves it as `evidence/<name>.txt`.
- `server.log` has one line per request: method, path, status.

A proof has all three: a screenshot of the action, a screenshot of the resulting screen, and the server-side side effect (a row, or a request line). Drive the app as a user would. Approve pairing through the settings page, not with curl, and start sessions with the on-screen picker, not the API. Record which entry point you used and on which device. A feature proven on the emulator says nothing about the real phone's background playback, picture-in-picture or rotation, so report those as emulator-only until a real device covers them.

## macOS

The script runs on macOS as well as Linux. On an Apple Silicon Mac the setup is different:

- Tools: `brew install mise podman` and `brew install --cask android-commandlinetools`. Then run `mise install` in the repo root, and `podman machine init && podman machine start` for the local Postgres. Without podman or docker, `$V up` stops and says so. The podman VM doesn't start at login, so run `podman machine start` after a reboot.
- SDK: install into `~/Android/Sdk`, the path the script and `mise.toml` use. `sdkmanager` needs `JAVA_HOME`, so set it to mise's Java (`mise where java`). Install `platform-tools`, `platforms;android-37.0`, `emulator` and `cmdline-tools;latest`. Use the SDK's own `cmdline-tools/latest/bin/avdmanager`, because Homebrew's version doesn't find system images in `~/Android/Sdk`.
- AVDs use arm64 images:
  - `phone-sim`: `system-images;android-36;google_apis;arm64-v8a` with `-d pixel_6`, then the same `config.ini` edits as above. Boots in about 70 s.
  - `firetv-sim`: `system-images;android-31;android-tv;arm64-v8a` with `-d tv_1080p`. This is Android 12, not 11, because there's no arm64 TV image for 11. The TV app supports Android 7.1 and up, so it runs.
- Real devices: macOS has no `ufw`. Use the adb reverse tunnel above, or allow the server binary when the macOS firewall asks.
- Waiting for the app: on a cold emulator, `$V install` can launch the app before the launcher is ready, and you're left on the home screen. If so, open it with `$V tap-text 'anti-social'`.

## Cleanup

`$V down` stops only the server and emulator this run started (checked by PID and command line), drops the run's database, and deletes the server binary and the token. Screenshots, dumps, evidence and logs stay in `.verify/<run-id>/`. Run it after every run, failed ones included. Close the browser session with `mise exec node@26.7.0 -- agent-browser close`.

## Real devices

- The Fire TV (`192.168.2.56:5555`) and the owner's phone (a OnePlus 12 on Android 16, over wireless debugging: `adb pair`, then `adb connect`) are the owner's real devices, paired with production. A debug install goes beside the release build (the `.dev` ids), which stays installed and paired. Never build with `-PantiSocialIdSuffix=` (empty) for these devices: that targets the released app's ids. Ask the owner before installing on either.
- Without touching the firewall, tunnel the server over adb instead: `$V adb reverse tcp:38481 tcp:38080`, then `echo http://127.0.0.1:38481 > .verify/current/server_url` before `$V install`. (Port 38080 was taken on the phone itself.) Remove it afterwards with `$V adb reverse --remove-all`.
- A real device reaches this machine's server at its LAN IP, which `$V device` works out. On Linux, the firewall has to allow port 38080 from 192.168.2.0/24 (`sudo ufw allow from 192.168.2.0/24 to any port 38080 proto tcp`). Ask the owner to add the rule, and to delete it afterwards.
- To check against production instead (`https://api.yt.nautilus.voltr.org`), use the device as the owner has it. That spends the owner's real budget, so ask first.
