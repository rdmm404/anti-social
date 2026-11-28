/**
 * Which youtube.com pages the extension keeps. Anything it doesn't know is sent home, so a new
 * kind of feed can't show up unnoticed.
 */

export type Page = "home" | "search" | "watch" | "channel" | "playlist" | "other";

export type Route =
  | { page: Page }
  /** Not a page we keep. Go to this path instead. */
  | { redirect: string };

const VIDEO_ID = /^[\w-]{11}$/;
/** Paths that carry a video ID and play as a regular video. A Short is a video like any other. */
const ID_PATHS = new Set(["shorts", "live", "embed", "v"]);
const CHANNEL_PREFIXES = new Set(["channel", "c", "user"]);
/** YouTube's own plumbing: signing in, leaving through a link, account pages, terms. */
const PLUMBING = new Set(["redirect", "signin", "logout", "account", "t"]);

export function route(url: string | URL): Route {
  const { pathname, searchParams } = new URL(url, "https://www.youtube.com");
  const parts = pathname.split("/").filter(Boolean);
  const first = parts[0];
  if (first === undefined) return { page: "home" };

  if (first === "watch") {
    return VIDEO_ID.test(searchParams.get("v") ?? "") ? { page: "watch" } : { redirect: "/" };
  }
  if (ID_PATHS.has(first)) {
    const id = parts[1] ?? "";
    if (!VIDEO_ID.test(id)) return { redirect: "/" };
    const start = searchParams.get("t") ?? searchParams.get("start");
    return { redirect: `/watch?v=${id}${start ? `&t=${encodeURIComponent(start)}` : ""}` };
  }
  if (first === "results") return searchParams.get("search_query")?.trim() ? { page: "search" } : { redirect: "/" };
  if (first === "playlist") return searchParams.get("list") ? { page: "playlist" } : { redirect: "/" };
  if (first.startsWith("@") || (CHANNEL_PREFIXES.has(first) && parts.length > 1)) return { page: "channel" };
  if (PLUMBING.has(first)) return { page: "other" };
  return { redirect: "/" };
}

/** Where a link should lead instead, or null to leave it alone. Links off youtube.com are left alone. */
export function rewritten(href: string): string | null {
  let url: URL;
  try {
    url = new URL(href, "https://www.youtube.com");
  } catch {
    return null;
  }
  if (url.hostname !== "www.youtube.com" && url.hostname !== "youtube.com") return null;
  const to = route(url);
  return "redirect" in to ? to.redirect : null;
}

/** Where the search box sends what was typed: a pasted YouTube link opens, anything else is searched for. */
export function searchTarget(text: string): string | null {
  const query = text.trim();
  if (!query) return null;
  const link = /^(?:https?:\/\/)?(?:www\.|m\.)?(youtube\.com|youtu\.be)\/(\S*)$/i.exec(query);
  if (link) {
    const rest = link[2] ?? "";
    // youtu.be/<id> is a video.
    const path = link[1]?.toLowerCase() === "youtu.be" ? `/v/${rest}` : `/${rest}`;
    const to = route(path);
    if ("redirect" in to) return to.redirect === "/" ? `/results?search_query=${encodeURIComponent(query)}` : to.redirect;
    if (to.page !== "home" && to.page !== "other") return path;
  }
  return `/results?search_query=${encodeURIComponent(query)}`;
}
