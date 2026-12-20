# Vision

Why anti-social exists, who it's for, and where it's going. How it works today is in [architecture/](architecture/overview.md). What's left is in [the roadmap](roadmap.md).

## The purpose

anti-social is a YouTube client for people who want to watch less. It lets you watch what you chose to watch and stops there.

YouTube is built to keep you on it: a feed, recommendations, autoplay, Shorts, thumbnails and titles written to be clicked. anti-social takes those out and puts a limit in their place. A server keeps a daily budget of minutes and a number of videos per sitting, and every client plays YouTube under that budget's rules.

I started it because the screen-time apps I used only count while the screen is on. Put a video on in the background, go do something else, and none of it counts against your quota. anti-social keeps you accountable with the screen off: the budget counts what plays, not what's on screen.

The other reason: every blocker and alternative client I've tried puts the work on the user. NewPipe let me turn the feed off, but only after I found the setting, and there were still recommendations after every video to jump from and keep browsing. I haven't seen one place where it's all figured out for you. anti-social is meant to be that: tuned from the start so you want to use it less, with the burden on us, not you. You install it, we block the old app, and that's all you have to do.

## The problem

The next video is already on screen when the urge to keep watching is strongest. So the rules are made at a calmer time and are hard to undo in the moment.

- **Choose before you browse.** A session is a number of videos, 1 to 3, picked before anything tempting is on screen. Search, channels and playlists stay closed until you answer.
- **Limits that can't be loosened on the spot.** A tighter limit applies at once. A looser one waits out a cooling-off period, so it's decided calmly. Settings live on the server, so a device can't undo them.
- **A budget that counts real watching.** Each second of a video is charged once a day. Two devices, replays and seeking back don't change the cost.
- **No hooks.** No feed, no recommendations, no autoplay, no end screens, no Shorts shelves. A Short is just a video. Thumbnails are frames YouTube generates from the video, never the uploader's pick, and titles are stripped of shouting.
- **Only what you ask for.** You can still search, follow channels and keep playlists. Nothing is put in front of you that you didn't ask for.

## Who it's for

For me first. It started as a self-hosted server for one user, and the first milestones still serve one person. Then for people who feel the same way and can't run a server: that is why one hosted server, open source and self-hostable, has to serve everyone (ADR 0001).

Beyond me, it's for anyone who wants to use these platforms without losing time to the algorithm: an alternative that limits how much you use it and respects your time.

## Principles

- **Opinionated by default, nothing to set up.** No feed to turn off, no setting to find. It ships tuned to make you want it less, and the work of figuring that out is ours, not the user's. Blocking the app it replaces is part of the job (see milestone 4 in [the roadmap](roadmap.md)).
- **The person being held back is the user in a weak moment, not an attacker.** Bypassing should take deliberate effort. It doesn't have to be impossible (ADR 0001, ADR 0003).
- **The server decides how much. The client does the playing.** The server stays small and never carries video, so hosting it for many people is cheap and YouTube doesn't block it (ADR 0001).
- **No one has to say who they are.** An account is a random ID with no email or password. Each device holds its own token. ADR 0004 meant the server to hold no readable watch history, but today it keeps one (see [server.md](architecture/server.md#data)). The server never holds a Google credential (ADR 0005).
- **Don't bring back YouTube's interface.** YouTube's embedded player is out because it brings back related videos (ADR 0002).
- **Same rules on every device.** The phone, the TV and the browser share one budget and the same session gate.
- **Open.** The code is open source. The SponsorBlock data it will use is CC BY-NC-SA, so it's credited and the hosted service can't be sold without the SponsorBlock maintainers' agreement (ADR 0002).

## What it deliberately won't do

- **Be in the Play Store.** The Play Store doesn't allow apps that fetch YouTube streams, so the Android apps are sideloaded, and I accept that (ADR 0002).
- **Stop a determined person.** Turning the app off or using another browser gets around it, and that's accepted.
- **Hold your Google account.** Each client talks to YouTube with its own token or browser session. The server never sees a Google credential (ADR 0005).
- **Know who you are.** No email, no password, no profile (ADR 0004).
- **Play without a check-in.** A client that can't ask the server stops once its last expiry passes. A watch page where the extension can't find the video is blocked, not left open.
- **Show a feed.** The README's old "Later" list had a curated feed of useful videos, in the spirit of hackertube.org. That is not decided.
- **Stop ads or count them.** Ads aren't stopped, and their time isn't charged.

## The long-term aim

One app for using every platform on purpose, not just YouTube. It isn't scheduled. YouTube comes first and has to be good, and then the same idea goes on to Reddit, Instagram, Facebook and X: restyled websites, not clients of our own, because those platforms offer no API for reading a feed that lasts. The same budget would apply, counted in things instead of minutes: "N posts a day", with a session that asks how many you want. See "Other platforms" in [the roadmap](roadmap.md) for how.

That is still the aim: not just YouTube, but a whole suite of social media alternatives that limit your usage and respect your time, so people can use them instead of losing hours to algorithms and feeds. I don't know if it'll ever happen, but it's where this is headed.
