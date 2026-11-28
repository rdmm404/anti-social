import { bar } from "./bar";
import * as budget from "./budget";
import { controls } from "./controls";
import { home } from "./home";
import { rewritten, route, type Page } from "./routes";
import { autoplayOff, cleanTitles, favicon, shortsChips } from "./page";
import { pageChanged, startPlayer } from "./player";
import { recolour } from "./recolour";

const root = document.documentElement;

/** Marks the page for the stylesheet, or leaves a page we don't keep. */
function enforce(): void {
  const to = route(location.href);
  if ("redirect" in to) {
    root.dataset.asPage = "blocked";
    location.replace(to.redirect);
    return;
  }
  root.dataset.asPage = to.page;
  favicon();
  bar(to.page);
  home(to.page === "home");
  budget.setPage(to.page);
  pageChanged();
  controls();
  if (to.page !== "watch") for (const video of document.querySelectorAll("video")) video.pause();
}

enforce();
recolour();
startPlayer();
// YouTube changes pages without loading them. The Navigation API sees every such change.
navigation.addEventListener("currententrychange", enforce);
document.addEventListener("yt-navigate-finish", enforce);

// A link to a page we don't keep goes where the page itself would send you: a Short opens as a video.
document.addEventListener(
  "click",
  (event) => {
    if (event.defaultPrevented || event.button !== 0) return;
    const link = event.composedPath().find((el): el is HTMLAnchorElement => el instanceof HTMLAnchorElement && !!el.href);
    const target = link && rewritten(link.href);
    if (!target) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    if (event.ctrlKey || event.metaKey || event.shiftKey) window.open(target, "_blank", "noopener");
    else location.assign(target);
  },
  true,
);

// Video plays on the watch page only: no channel trailers, previews or miniplayer.
document.addEventListener(
  "play",
  (event) => {
    if (root.dataset.asPage !== "watch" && event.target instanceof HTMLVideoElement) event.target.pause();
  },
  true,
);

let queued = false;
new MutationObserver(() => {
  if (queued) return;
  queued = true;
  requestAnimationFrame(() => {
    queued = false;
    bar((root.dataset.asPage ?? "other") as Page);
    home(root.dataset.asPage === "home");
    recolour();
    budget.draw();
    controls();
    cleanTitles();
    shortsChips();
    favicon();
    autoplayOff();
  });
}).observe(root, { childList: true, subtree: true, characterData: true });

// inpage.ts says which channel or video the page shows by writing it on <html>.
new MutationObserver(controls).observe(root, { attributes: true, attributeFilter: ["data-as-channel", "data-as-video"] });
// The end of a video changes no element, so it's listened for: the next one is offered then.
for (const type of ["ended", "play"]) document.addEventListener(type, controls, true);
