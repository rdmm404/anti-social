import { cleanTitle } from "./titles";

/** Every place YouTube puts a video's title. */
const TITLES = [
  "#video-title",
  "ytd-watch-metadata h1 yt-formatted-string",
  ".yt-lockup-metadata-view-model__title",
  ".ytLockupMetadataViewModelTitle",
  ".ytp-title-link",
].join(",");

const SUFFIX = " - YouTube";

/** De-shout the titles on the page. Safe to call again and again: a clean title stays as it is. */
export function cleanTitles(): void {
  for (const el of document.querySelectorAll<HTMLElement>(TITLES)) {
    // The innermost element holding the whole title, so YouTube's wrappers stay.
    let target: Element = el;
    while (target.childElementCount === 1 && target.firstElementChild!.textContent === target.textContent) {
      target = target.firstElementChild!;
    }
    const text = target.textContent ?? "";
    const clean = cleanTitle(text);
    if (text.trim() && clean !== text.trim()) target.textContent = clean;
    if (el.title) {
      const tip = cleanTitle(el.title);
      if (tip !== el.title) el.title = tip;
    }
  }
  if (document.title.endsWith(SUFFIX)) {
    const name = document.title.slice(0, -SUFFIX.length);
    const clean = cleanTitle(name);
    if (clean !== name) document.title = clean + SUFFIX;
  }
}

/** Mark the "Shorts" filter chip on search for hide.css. Nothing but its text tells it apart. */
export function shortsChips(): void {
  for (const chip of document.querySelectorAll<HTMLElement>("yt-chip-cloud-chip-renderer:not([data-as-shorts])")) {
    if (chip.textContent?.trim() === "Shorts") chip.dataset.asShorts = "";
  }
}

/** Turn off "autoplay next video" whenever YouTube has it on. The switch itself is hidden. */
export function autoplayOff(): void {
  document.querySelector<HTMLElement>('.ytp-autonav-toggle-button[aria-checked="true"]')?.click();
}

/** Our mark, as on the phone and TV apps: the accent bar on the background. */
const ICON =
  "data:image/svg+xml," +
  encodeURIComponent(
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32"><rect width="32" height="32" fill="#181825"/><rect x="7" y="13" width="18" height="6" fill="#bd93f9"/></svg>',
  );

/**
 * Our icon on the tab, in place of YouTube's. YouTube's own <link>s stay and point at ours:
 * its scripts look them up, and taking them out can stop the page from starting.
 * Safe to call again and again.
 */
export function favicon(): void {
  if (!document.head) return;
  const links = document.head.querySelectorAll<HTMLLinkElement>('link[rel~="icon"]');
  for (const link of links) {
    if (link.href === ICON) continue;
    link.type = "image/svg+xml";
    link.removeAttribute("sizes");
    link.href = ICON;
  }
  if (links.length) return;
  const ours = document.createElement("link");
  ours.rel = "icon";
  ours.type = "image/svg+xml";
  ours.href = ICON;
  document.head.append(ours);
}
