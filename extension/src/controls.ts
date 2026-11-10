import * as budget from "./budget";
import { h, keepKeys } from "./dom";
import { videosText } from "./format";
import * as library from "./library";
import type { Failure } from "./messages";

/**
 * Our own controls on YouTube's pages, where its own are hidden (hide.css): Subscribe on a
 * channel page and Save on a watch page. Both keep the library on our server.
 */

const SUBSCRIBE = "as-subscribe";
const SAVE = "as-save";
const DIALOG = "as-dialog";

type ChannelInfo = { id: string; name: string; path: string };
type VideoInfo = { id: string; title: string; channel: string; duration: number | null };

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
  const info = parsed<ChannelInfo>(document.documentElement.dataset.asChannel);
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
  subscribeButton(page === "channel" ? pageChannel() : null);
  saveButton(page === "watch");
  if (page !== "watch") document.getElementById(DIALOG)?.remove();
}

function subscribeButton(channel: ChannelInfo | null): void {
  let button = document.getElementById(SUBSCRIBE) as HTMLButtonElement | null;
  // YouTube's own Subscribe sits in this row, which hide.css hides.
  const row = document.querySelector("yt-page-header-view-model yt-flexible-actions-view-model");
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

  const item: library.Item = { id: video.id, title: video.title, channel: video.channel, duration: video.duration };
  const add = async (id: number, name: string) => {
    const result = await library.addToPlaylist(id, item);
    if (!result.ok) return void body.prepend(failure(result));
    dialog.close();
    note(`Saved to ${name}`);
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
      const choice = h("button", { type: "button", class: "as-choice" }, h("span", {}, p.name), h("span", { class: "as-muted" }, videosText(p.count)));
      choice.addEventListener("click", () => void add(p.id, p.name));
      return choice;
    }),
    create,
  );
  (body.querySelector("button, input") as HTMLElement | null)?.focus();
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
