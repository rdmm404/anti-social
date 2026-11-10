import * as budget from "./budget";
import { h, keepKeys } from "./dom";
import { clock, dayText, minutesText, videosText } from "./format";
import * as library from "./library";
import type { Failure, Result } from "./messages";
import { searchTarget } from "./routes";
import { cleanTitle, frameUrl } from "./titles";

/**
 * Home, in place of YouTube's feed: the search box, and the library kept on our server. The part
 * after the # picks what's under the search box: subscriptions and playlists, one playlist
 * (#playlist/3), or history and usage (#history).
 */

declare const SERVER: string;

const ID = "as-home";
const TITLE = "anti-social";

type View = { kind: "library" } | { kind: "playlist"; id: number } | { kind: "history" };

function viewOf(hash: string): View {
  const playlist = /^#playlist\/(\d+)$/.exec(hash);
  if (playlist) return { kind: "playlist", id: Number(playlist[1]) };
  return hash === "#history" ? { kind: "history" } : { kind: "library" };
}

/** The hash that's drawn, or null when home isn't showing. */
let shown: string | null = null;
/** Counts loads, so an answer that arrives after the view changed is dropped. */
let loads = 0;
let pairState = "";

export function home(show: boolean): void {
  const existing = document.getElementById(ID);
  if (!show) {
    existing?.remove();
    shown = null;
    return;
  }
  // YouTube leaves the last video's title on the tab when it changes page without loading.
  if (document.title !== TITLE) document.title = TITLE;
  if (!document.body) return;
  if (!existing) {
    document.body.append(shell());
    shown = null;
  }
  if (shown !== location.hash) {
    shown = location.hash;
    void load();
  }
}

budget.onUpdate(() => {
  const usage = document.querySelector(`#${ID} .as-usage`);
  if (usage) usage.textContent = budget.meterText();
  // Pairing started, got its code, failed or went through: the view shows each.
  const state = JSON.stringify(budget.pairing());
  if (shown !== null && state !== pairState) void load();
  pairState = state;
});

function shell(): HTMLElement {
  const input = h("input", {
    type: "search",
    name: "q",
    placeholder: "Search, or paste a YouTube link",
    autocomplete: "off",
    autofocus: true,
  });
  input.setAttribute("aria-label", "Search YouTube");
  const form = h("form", { role: "search" }, input, h("button", { type: "submit" }, "Search"));
  form.addEventListener("submit", (event) => {
    event.preventDefault();
    const target = searchTarget(input.value);
    if (target) location.assign(target);
  });
  const main = h(
    "main",
    { id: ID },
    h(
      "header",
      {},
      h("a", { class: "as-brand", href: "/" }, TITLE),
      h("nav", {}, h("a", { href: "/" }, "Library"), h("a", { href: "/#history" }, "History"), h("a", { href: SERVER, target: "_blank", rel: "noopener" }, "Settings")),
      h("span", { class: "as-usage" }, budget.meterText()),
    ),
    form,
    h("div", { class: "as-view" }),
  );
  keepKeys(main);
  queueMicrotask(() => input.focus());
  return main;
}

async function load(): Promise<void> {
  const mine = ++loads;
  const view = viewOf(location.hash);
  const root = document.getElementById(ID);
  if (!root) return;
  for (const link of root.querySelectorAll<HTMLAnchorElement>("nav a")) {
    const current = link.target !== "_blank" && viewOf(new URL(link.href).hash).kind === (view.kind === "playlist" ? "library" : view.kind);
    if (current) link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  }
  const content = budget.pairing() ? pairPanel() : await (view.kind === "playlist" ? playlistView(view.id) : view.kind === "history" ? historyView() : libraryView());
  if (mine !== loads) return;
  document.querySelector(`#${ID} .as-view`)?.replaceChildren(...content);
}

const reload = () => void load();

/** Runs a change, then draws the view again. One at a time. */
let busy = false;
async function change(action: () => Promise<Result<unknown>>): Promise<void> {
  if (busy) return;
  busy = true;
  try {
    const result = await action();
    if (!result.ok) return void showFailure(result);
    await load();
  } finally {
    busy = false;
  }
}

function showFailure(failure: Failure): void {
  if (failure.kind === "unpaired") return budget.fail(failure);
  document.querySelector(`#${ID} .as-view`)?.prepend(problem(failure));
}

const problem = (failure: Failure) => h("p", { class: "as-problem", role: "alert" }, failure.message);

function failed(failure: Failure): Node[] {
  if (failure.kind === "unpaired") {
    budget.fail(failure);
    return pairPanel();
  }
  return [problem(failure), button("Try again", reload)];
}

function button(label: string, action: () => void, quiet = false): HTMLButtonElement {
  const el = h("button", { type: "button", class: quiet ? "as-quiet" : "" }, label);
  el.addEventListener("click", action);
  return el;
}

function pairPanel(): Node[] {
  const state = budget.pairing();
  if (state?.code) {
    return [
      h("h2", {}, "Approve this browser"),
      h("p", { class: "as-muted" }, "Approve this code on the settings page, in the tab that just opened."),
      h("p", { class: "as-code" }, state.code),
    ];
  }
  const lines: Node[] = [
    h("h2", {}, "Pair this browser"),
    h("p", { class: "as-muted" }, "anti-social keeps your budget and your library on its server."),
  ];
  if (state?.error) lines.push(h("p", { class: "as-problem", role: "alert" }, state.error));
  return [...lines, button("Pair", () => void budget.startPairing())];
}

async function libraryView(): Promise<Node[]> {
  const [subs, lists] = await Promise.all([library.subscriptions(), library.playlists()]);
  if (!subs.ok) return failed(subs);
  if (!lists.ok) return failed(lists);

  const name = h("input", { type: "text", name: "name", placeholder: "New playlist", maxLength: 100, autocomplete: "off" });
  name.setAttribute("aria-label", "New playlist's name");
  const create = h("form", { class: "as-inline" }, name, h("button", { type: "submit", class: "as-quiet" }, "Create"));
  create.addEventListener("submit", (event) => {
    event.preventDefault();
    if (name.value.trim()) void change(() => library.createPlaylist(name.value.trim()));
  });

  return [
    h(
      "div",
      { class: "as-columns" },
      h(
        "section",
        {},
        h("h2", {}, "Subscriptions"),
        subs.value.length
          ? h("ul", { class: "as-list" }, ...subs.value.map((s) => h("li", {}, h("a", { href: library.channelPath(s.channel_id) }, s.name || s.channel_id))))
          : h("p", { class: "as-muted" }, "None yet. Subscribe from a channel's page."),
      ),
      h(
        "section",
        {},
        h("h2", {}, "Playlists"),
        lists.value.length
          ? h(
              "ul",
              { class: "as-list" },
              ...lists.value.map((p) => h("li", {}, h("a", { href: `/#playlist/${p.id}` }, p.name), h("span", { class: "as-muted" }, videosText(p.count)))),
            )
          : h("p", { class: "as-muted" }, "None yet. Save a video from its page, or start one here."),
        create,
      ),
    ),
  ];
}

/** A row for a video: its frame, title, and a line under it. */
function videoRow(id: string, title: string, under: string, action?: HTMLElement): HTMLElement {
  const href = `/watch?v=${id}`;
  return h(
    "li",
    { class: "as-video" },
    h("a", { href, tabIndex: -1 }, h("img", { src: frameUrl(id), alt: "", loading: "lazy", width: 120, height: 68 })),
    h("div", {}, h("a", { href, class: "as-title" }, cleanTitle(title) || id), h("span", { class: "as-muted" }, under)),
    action,
  );
}

async function playlistView(id: number): Promise<Node[]> {
  const list = await library.playlist(id);
  if (!list.ok) return list.kind === "refused" ? [problem(list), h("a", { href: "/" }, "Back to the library")] : failed(list);
  const { name, items } = list.value;

  // Deleting takes two clicks. There's no undo.
  const remove = button(
    "Delete playlist",
    () => {
      if (!remove.dataset.sure) {
        remove.dataset.sure = "1";
        remove.textContent = "Delete it for good?";
        return;
      }
      void (async () => {
        const result = await library.deletePlaylist(id);
        if (result.ok) location.assign("/");
        else showFailure(result);
      })();
    },
    true,
  );

  return [
    h("div", { class: "as-head" }, h("h2", {}, name), h("span", { class: "as-muted" }, videosText(items.length)), remove),
    items.length
      ? h(
          "ul",
          { class: "as-videos" },
          ...items.map((item) =>
            videoRow(
              item.id,
              item.title,
              [item.channel, item.duration ? clock(item.duration) : ""].filter(Boolean).join(" · "),
              button("Remove", () => void change(() => library.removeFromPlaylist(id, item.id)), true),
            ),
          ),
        )
      : h("p", { class: "as-muted" }, "Empty. Save a video from its page."),
  ];
}

async function historyView(): Promise<Node[]> {
  const [days, first] = await Promise.all([library.days(), library.watched(0)]);
  if (!days.ok) return failed(days);
  if (!first.ok) return failed(first);
  const today = days.value[0]?.day ?? "";
  const budgetSeconds = budget.status()?.budget_seconds ?? 0;
  const most = Math.max(budgetSeconds, ...days.value.map((d) => d.watched_seconds), 1);

  const usage = h(
    "ul",
    { class: "as-days" },
    ...days.value.map((d) => {
      const fill = h("span", {});
      fill.style.width = `${(d.watched_seconds / most) * 100}%`;
      const of = d.day === today && budgetSeconds ? ` of ${minutesText(budgetSeconds)}` : "";
      return h("li", {}, h("span", {}, dayText(d.day, today)), h("span", { class: "as-bar" }, fill), h("span", { class: "as-muted" }, minutesText(d.watched_seconds) + of));
    }),
  );

  const videos = h("ul", { class: "as-videos" });
  let offset = 0;
  const add = (page: library.WatchedVideo[]) => {
    offset += page.length;
    videos.append(
      ...page.map((v) => videoRow(v.video_id, v.title, [v.channel, dayText(v.day, today), `${minutesText(v.watched_seconds)} watched`].filter(Boolean).join(" · "))),
    );
    more.hidden = page.length < library.WATCHED_PAGE;
  };
  const more = button(
    "More",
    () =>
      void (async () => {
        const next = await library.watched(offset);
        if (next.ok) add(next.value);
        else showFailure(next);
      })(),
    true,
  );
  add(first.value);

  return [
    h("section", {}, h("h2", {}, "Usage"), usage),
    h("section", {}, h("h2", {}, "Watched"), offset ? videos : h("p", { class: "as-muted" }, "Nothing watched yet."), more),
  ];
}
