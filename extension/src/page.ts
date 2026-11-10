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

/** Turn off "autoplay next video" whenever YouTube has it on. The switch itself is hidden. */
export function autoplayOff(): void {
  document.querySelector<HTMLElement>('.ytp-autonav-toggle-button[aria-checked="true"]')?.click();
}
