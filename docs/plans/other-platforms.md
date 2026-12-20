# Idea: other platforms

The long-term aim ([vision](../vision.md)): one app for using every platform on purpose, not just YouTube. Not scheduled. Reddit, Instagram, Facebook and X would be restyled websites, not clients of our own. X sent Nitter a cease and desist in August 2026. Meta has no API for reading your feed and goes after scrapers. Reddit's logged-in website gives voting, commenting and subscriptions without an API key.

## One mechanism

Per-site rules for what to hide and what counts as a post, injected by the desktop extension and, on Android, by a WebView screen in our app (Chrome on Android has no extensions). The accessibility service from [blocking-and-sponsorblock.md](blocking-and-sponsorblock.md) blocks the official apps and the sites in browsers, and sends links to the app. The user logs in to their real account in the WebView.

## What each site keeps

- Instagram and Facebook: the Favorites or friends feeds, stories, DMs, events and birthdays. Reels, Explore, suggested posts and Marketplace are hidden.
- X: Following. For You, Explore, trends and Grok are hidden. Add X last, since it has shown it will send lawyers, and only ever hide things on its page.
- Reddit: subscriptions. r/popular, r/all, recommendations and app nags are hidden. Desktop Reddit can use old.reddit.com, which changes less often.

## Budget

"N things per day", with an optional time cap. A session asks how many things you want, as it already does for videos. A post counts once it's mostly on screen for about a second, once per budget day. Opening a thread or a carousel is one post. A feed page where the rules find no posts is treated as broken and blocked, so a stale selector can't silently turn the budget off.

The Go budget package knows nothing about YouTube. Keep "video" out of it where the YouTube work doesn't need it, so "posts" can be added.

## Risks

Selectors break whenever a site changes. Meta and X can detect WebViews and make logging in harder.

Done when one non-YouTube site, probably Reddit, works in the extension under the same budget.
