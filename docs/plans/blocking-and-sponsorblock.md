# Plan: blocking, updates and SponsorBlock

Milestone 4 of [the roadmap](../roadmap.md), for the Android apps. The extension's part (the installer and SponsorBlock in the browser) is in [desktop-distribution.md](desktop-distribution.md). None of this is built.

## Blocking YouTube on the phone (ADR 0002)

YouTube is blocked on the device without a VPN, because Android allows one VPN at a time and Tailscale has to keep working.

- The YouTube app is disabled once during setup with `adb shell pm disable-user com.google.android.youtube`. A setup screen walks through it.
- The app already handles youtube.com and youtu.be links. The owner enables them under App info → Open by default, because Android 12 and later don't let a sideloaded app claim them. The setup screen walks through that too.
- An accessibility service sends youtube.com in a browser, and a re-enabled YouTube app, to anti-social.

None of this depends on the network, so turning off Tailscale or switching to mobile data doesn't get around it. On my phone, YouTube is already disabled and another app redirects its links. The owner's YouTube blocker app must allow anti-social's hosts (youtube.com, youtubei.googleapis.com, `*.googlevideo.com`, i.ytimg.com), ideally per app.

## Blocking on the Fire TV

Best effort. Find out what Fire OS allows for Amazon's YouTube app (adb disable, uninstall) and whether an accessibility service can catch it and Silk.

## An in-app updater

In shared code for the phone and the TV: check GitHub Releases and offer to install. Today the TV updates through Downloader with a short link, and the phone by hand.

## SponsorBlock

Skips in `core` for the phone and the TV, with the categories set on the settings page. That adds a setting to the server: the settings API holds only `daily_minutes` and `session_gap_minutes` today. The data is CC BY-NC-SA 4.0: the apps credit it, and the hosted service can't be sold without the SponsorBlock maintainers' agreement.

## Slices

1. SponsorBlock skips and the categories setting. Done when a video with a known sponsor segment skips it on the phone and the TV, and the settings page changes which categories skip.
2. The updater. Done when an installed release finds a newer one on GitHub and installs it after a tap.
3. Phone blocking: the setup screen and the accessibility service. Done when, with the YouTube app re-enabled, opening it lands in anti-social, and a youtube.com page in Chrome does too.
4. Fire TV blocking, once the research says what's possible. Done when the findings are written here, and whatever they allow is built.
