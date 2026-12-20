# Plan: installing the extension

How the extension gets onto a machine and stays there. Today it's built per person and loaded unpacked ([architecture/extension.md](../architecture/extension.md#distribution-as-it-stands)). This is part of milestone 4 in [the roadmap](../roadmap.md).

## What a policy can do

Tried on 2026-11-10 with Chromium 155 on Linux, without touching the real install. Chromium ran under `bwrap --dev-bind / / --bind <scratch dir> /etc/chromium/policies/managed`, so a scratch folder stood in for the policy folder. No root, nothing to undo.

The policy file held `ExtensionInstallForcelist` (`<extension id>;<update URL>`), `IncognitoModeAvailability: 1`, `BrowserGuestModeEnabled: false` and `BrowserAddPersonEnabled: false`.

- Force-install works from our own URL, with no Web Store. It needs the extension packed as a `.crx` (`chromium --pack-extension=dist --pack-extension-key=key.pem`) and an `updates.xml` beside it naming the ID and version. The ID comes from the key, so the key has to be kept.
- A new profile gets the extension by itself, fetched from the update URL on first start.
- It can't be turned off or removed. `chrome://extensions` says "Installed by enterprise policy", the switch is disabled and Remove is gone.
- `--incognito` opens a regular window with the extension running.
- `--disable-extensions` and `--disable-extensions-except` on the command line get around it. No policy closes that. It's as deliberate as opening another browser.
- Guest windows and adding a profile were accepted by the policy but not tried by hand.
- The real folder is `/etc/chromium/policies/managed/` (Chrome: `/etc/opt/chrome/policies/managed/`) and needs root. Undoing it is deleting our one file.

## Decision: an unlisted Web Store listing

Decided by the owner on 2026-11-28.

The experiment ran on Linux. On macOS and Windows, Chromium only force-installs an extension from outside the Web Store when the machine is managed: enrolled in MDM on a Mac, domain-joined or in Chrome Browser Cloud Management on Windows. Microsoft documents this for Edge, which shares the Chromium policy code. It isn't checked on Chrome or Helium. A personal machine isn't managed, so a self-hosted `.crx` would be ignored there.

So the extension goes to the Chrome Web Store as unlisted: not in search or browsing, but anyone with the link, or a policy naming its ID, can install it. Store extensions force-install on unmanaged machines. It's still reviewed, each update included. The store updates it, so there's no `.crx`, `updates.xml` or signing key to host. Going public later is one setting.

Not done yet: the listing doesn't exist, and nothing below is built.

## What changes

- **One build for everyone.** The server URL can't be baked in anymore. The installer's policy passes it through managed storage (`3rdparty.extensions.<id>`, read with `chrome.storage.managed`), which is untried. Without the installer, the extension needs a small screen to enter the server, and the host permission for it is requested at runtime.
- **The installer** sets the force-install by store ID and the server URL, and turns off incognito, guest windows and adding profiles. Per OS: a signed `.mobileconfig` on macOS (approved in System Settings, removing it undoes everything), registry policies from an `.msi` or small `.exe` on Windows, the JSON file above on Linux. A desktop app wrapping them (Tauri, say) is optional.
- **The listing** needs a developer account (a one-time fee), an icon, a description, screenshots and the privacy disclosures.
- **SponsorBlock** skips in the extension, on YouTube's own `<video>` element, with the categories from the settings page (milestone 4).

To check first: that Helium and Chrome on macOS ignore a self-hosted force-install on an unmanaged Mac and honour a store one.

## Slices

1. Check the macOS question above on Chrome and Helium. Done when the answer is written here.
2. Managed storage and the fallback screen: one build that takes its server from `chrome.storage.managed`, or from a screen when there's none. Done when the same `dist` pairs against two different servers.
3. The listing, unlisted. Done when the owner installs it from the link on a second machine and it pairs.
4. The installer for the owner's OS, then the others. Done when a fresh profile on a clean machine has the extension, can't remove it, and has no incognito window.
