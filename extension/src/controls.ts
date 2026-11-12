import * as budget from "./budget";
import { h, keepKeys } from "./dom";
import { videosText } from "./format";
import { fromList, markFromList } from "./fromlist";
import * as library from "./library";
import type { Failure } from "./messages";
import { cleanTitle } from "./titles";

/**
 * Our own controls on YouTube's pages, where its own are hidden (hide.css): Subscribe on channel
 * and watch pages, Save on a watch page, and the next video of the playlist it was opened from.
 * They keep the library on our server.
 */

const SUBSCRIBE = "as-subscribe";
const SAVE = "as-save";
const DIALOG = "as-dialog";
const NEXT = "as-next";
const END = "as-end";

type ChannelInfo = { id: string; name: string };
type VideoInfo = { id: string; title: string; channel: string; channel_id?: string; duration: number | null };

function parsed<T>(json: string | undefined): T | null {
  try {
    return json ? (JSON.parse(json) as T) : null;
  } catch {
    return null;
  }
}

/** "/@name/videos" and "/@name" are the same channel; so are "/channel/UC…" and "/channel/UC…/about". */
const channelRoot = (path: string) => {
  const parts = path.split("/").filter(Boolean);
  return parts.slice(0, parts[0]?.startsWith("@") ? 1 : 2).join("/").toLowerCase();
};

/** The channel this page shows, as inpage.ts left it. Null until YouTube has loaded the page. */
function pageChannel(): ChannelInfo | null {
  const info = parsed<ChannelInfo & { path: string }>(document.documentElement.dataset.asChannel);
  return info && channelRoot(info.path) === channelRoot(location.pathname) ? info : null;
}

function pageVideo(): VideoInfo | null {
  const id = new URL(location.href).searchParams.get("v");
  if (!id) return null;
  const info = parsed<VideoInfo>(document.documentElement.dataset.asVideo);
  if (info?.id === id) return info;
  // What the page shows, if YouTube's own data didn't come through.
  if (document.querySelector("ytd-watch-flexy")?.getAttribute("video-id") !== id) return null;
  const text = (selector: string) => document.querySelector(selector)?.textContent?.trim() ?? "";
  const title = text("ytd-watch-metadata h1");
  return title ? { id, title, channel: text("ytd-watch-metadata ytd-channel-name a"), duration: null } : null;
}

/** The channels subscribed to, by ID. Null until the server has answered. */
let subscribed: Set<string> | null = null;
let asking = false;
let busy = false;

async function loadSubscriptions(): Promise<void> {
  if (asking) return;
  asking = true;
  const result = await library.subscriptions();
  asking = false;
  if (result.ok) subscribed = new Set(result.value.map((s) => s.channel_id));
  else if (result.kind === "unpaired") budget.fail(result);
  controls();
}

async function toggle(channel: ChannelInfo): Promise<void> {
  if (busy || !subscribed) return;
  busy = true;
  const on = subscribed.has(channel.id);
  const result = on ? await library.unsubscribe(channel.id) : await library.subscribe({ channel_id: channel.id, name: channel.name });
  busy = false;
  if (result.ok) on ? subscribed.delete(channel.id) : subscribed.add(channel.id);
  else if (result.kind === "unpaired") budget.fail(result);
  else note(result.message);
  controls();
}

/** Draws our controls where they belong. Safe to call again and again. */
export function controls(): void {
  const page = document.documentElement.dataset.asPage;
  const video = page === "watch" ? pageVideo() : null;
  const videoChannel = video?.channel_id ? { id: video.channel_id, name: video.channel } : null;
  subscribeButton(page === "channel" ? pageChannel() : videoChannel);
  saveButton(page === "watch");
  nextVideo(page === "watch" ? new URL(location.href).searchParams.get("v") : null);
  if (page !== "watch") document.getElementById(DIALOG)?.remove();
}

function subscribeButton(channel: ChannelInfo | null): void {
  let button = document.getElementById(SUBSCRIBE) as HTMLButtonElement | null;
  // Where YouTube's own Subscribe was (hide.css hides it): after the channel header's actions,
  // or after the channel's name under a video.
  const row =
    document.documentElement.dataset.asPage === "channel"
      ? document.querySelector("yt-page-header-view-model yt-flexible-actions-view-model")
      : document.querySelector("ytd-watch-metadata #owner ytd-video-owner-renderer");
  if (!channel || !row) return void button?.remove();
  if (!subscribed) return void loadSubscriptions();
  if (button?.dataset.channel !== channel.id) {
    button?.remove();
    button = h("button", { id: SUBSCRIBE, type: "button" });
    button.dataset.channel = channel.id;
    button.addEventListener("click", () => void toggle(channel));
  }
  const on = subscribed.has(channel.id);
  const label = on ? "Subscribed" : "Subscribe";
  if (button.textContent !== label) button.textContent = label;
  button.setAttribute("aria-pressed", String(on));
  if (button.previousElementSibling !== row) row.after(button);
}

function saveButton(show: boolean): void {
  const existing = document.getElementById(SAVE);
  // Beside Share, where YouTube's own Save was.
  const row = document.querySelector("ytd-watch-metadata #top-level-buttons-computed");
  if (!show || !row) return void existing?.remove();
  if (existing?.parentElement === row) return;
  const button = existing ?? h("button", { id: SAVE, type: "button" }, "Save");
  if (!existing) button.addEventListener("click", () => void openDialog());
  row.append(button);
}

async function openDialog(): Promise<void> {
  const video = pageVideo();
  if (!video) return note("Can't tell which video this is yet. Try again in a moment.");
  document.getElementById(DIALOG)?.remove();
  const body = h("div", { class: "as-body" }, h("p", { class: "as-muted" }, "Loading…"));
  const close = h("button", { type: "button", class: "as-quiet" }, "Close");
  const dialog = h("dialog", { id: DIALOG }, h("h2", {}, "Save to a playlist"), body, close);
  close.addEventListener("click", () => dialog.close());
  dialog.addEventListener("close", () => dialog.remove());
  // A click on the backdrop closes it.
  dialog.addEventListener("click", (event) => {
    if (event.target === dialog) dialog.close();
  });
  keepKeys(dialog);
  document.body.append(dialog);
  dialog.showModal();

  const lists = await library.playlists();
  if (!lists.ok) return void body.replaceChildren(failure(lists));
  // Which already hold it. A playlist that won't load just isn't marked.
  const contents = await Promise.all(lists.value.map((p) => library.playlist(p.id)));
  const holds = new Set<number>();
  for (const result of contents) if (result.ok && result.value.items.some((it) => it.id === video.id)) holds.add(result.value.id);

  const item: library.Item = { id: video.id, title: video.title, channel: video.channel, duration: video.duration };
  const add = async (id: number, name: string) => {
    const result = await library.addToPlaylist(id, item);
    if (!result.ok) return void body.prepend(failure(result));
    dialog.close();
    note(`Saved to ${name}`);
  };
  const remove = async (id: number, name: string) => {
    const result = await library.removeFromPlaylist(id, video.id);
    if (!result.ok) return void body.prepend(failure(result));
    dialog.close();
    note(`Removed from ${name}`);
  };

  const name = h("input", { type: "text", placeholder: "New playlist", maxLength: 100, autocomplete: "off" });
  name.setAttribute("aria-label", "New playlist's name");
  const create = h("form", { class: "as-inline" }, name, h("button", { type: "submit" }, "Create and save"));
  create.addEventListener("submit", (event) => {
    event.preventDefault();
    const text = name.value.trim();
    if (!text) return;
    void (async () => {
      const made = await library.createPlaylist(text);
      if (made.ok) await add(made.value, text);
      else body.prepend(failure(made));
    })();
  });

  body.replaceChildren(
    ...lists.value.map((p) => {
      const saved = holds.has(p.id);
      // A playlist that holds it says so, and a click takes it out again.
      const choice = h(
        "button",
        { type: "button", class: "as-choice", title: saved ? `Remove from ${p.name}` : `Save to ${p.name}` },
        h("span", {}, p.name),
        h("span", { class: saved ? "as-saved" : "as-muted" }, saved ? "Saved" : videosText(p.count)),
      );
      choice.setAttribute("aria-pressed", String(saved));
      choice.addEventListener("click", () => void (saved ? remove(p.id, p.name) : add(p.id, p.name)));
      return choice;
    }),
    create,
  );
  (body.querySelector("button, input") as HTMLElement | null)?.focus();
}

/** The next video in the playlist this one was opened from, once the server has said. */
type Next = { list: number; name: string; item: library.Item };
let next: { video: string; list: number; found: Next | null | "asking" } | null = null;

async function findNext(video: string, list: number): Promise<void> {
  const playlist = await library.playlist(list);
  if (next?.video !== video || next.list !== list) return;
  // A missing next video only means no link to it, so a failure stays quiet, as on the phone.
  const items = playlist.ok ? playlist.value.items : [];
  const index = items.findIndex((it) => it.id === video);
  const item = index >= 0 ? items[index + 1] : undefined;
  next.found = item && playlist.ok ? { list, name: playlist.value.name, item } : null;
  controls();
}

/** "Next in <playlist>" under the video, and again over the player when the video ends. */
function nextVideo(video: string | null): void {
  const list = video ? fromList(video) : null;
  if (video && list !== null && (next?.video !== video || next.list !== list)) {
    next = { video, list, found: "asking" };
    void findNext(video, list);
  }
  const found = video && list !== null && next?.found && next.found !== "asking" ? next.found : null;
  nextLink(found);
  endPanel(found);
}

function nextAnchor(found: Next, id: string, ...children: (Node | string)[]): HTMLAnchorElement {
  const link = h("a", { id, href: `/watch?v=${found.item.id}` }, ...children);
  link.dataset.video = found.item.id;
  link.addEventListener("click", () => markFromList(found.list, found.item.id));
  return link;
}

function nextLink(found: Next | null): void {
  let link = document.getElementById(NEXT);
  // Under the title row: the channel, Subscribe, Like and Save.
  const row = document.querySelector("ytd-watch-metadata #top-row");
  if (!found || !row) return void link?.remove();
  if (link?.dataset.video !== found.item.id) {
    link?.remove();
    link = nextAnchor(found, NEXT, h("span", { class: "as-muted" }, `Next in ${found.name}`), h("span", {}, cleanTitle(found.item.title) || found.item.id));
  }
  if (link.previousElementSibling !== row) row.after(link);
}

function endPanel(found: Next | null): void {
  let panel = document.getElementById(END);
  const player = document.querySelector("#movie_player");
  const video = player?.querySelector("video");
  // YouTube's own end screen is hidden. This one only offers what the playlist says comes next.
  if (!found || !player || !video?.ended) return void panel?.remove();
  if (panel?.dataset.video !== found.item.id) {
    panel?.remove();
    const go = nextAnchor(found, "", `Next: ${cleanTitle(found.item.title) || found.item.id}`);
    go.removeAttribute("id");
    panel = h("div", { id: END }, h("div", { class: "as-panel" }, h("p", {}, "That was the video."), h("p", { class: "as-muted" }, `From ${found.name}`), go));
    panel.dataset.video = found.item.id;
  }
  if (panel.parentElement !== player) player.append(panel);
}

function failure(f: Failure): HTMLElement {
  if (f.kind === "unpaired") budget.fail(f);
  return h("p", { class: "as-problem", role: "alert" }, f.message);
}

/** A line at the bottom of the page that goes away by itself. */
function note(text: string): void {
  document.getElementById("as-note")?.remove();
  const el = h("div", { id: "as-note", role: "status" }, text);
  document.body.append(el);
  setTimeout(() => el.remove(), 4000);
}
