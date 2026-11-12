import { minutesText, timeOfDay, videosText } from "./format";
import { ask, type Failure, type Result, type Status } from "./messages";
import type { Page } from "./routes";
import type { Hold } from "./watch";

/**
 * Where the account stands, kept fresh from the server, and the two things drawn from it: the
 * meter in our bar and the session gate. With no session open, the gate covers search, channel
 * and playlist pages. A watch page goes by its video's check-ins instead (player.ts), as on
 * the phone. Anything that stops us knowing the budget (unpaired, server down, a watch page with
 * no video to measure) gates too: no budget, no watching.
 */

type View =
  | { kind: "loading" }
  | { kind: "status"; status: Status }
  | { kind: "unpaired"; code?: string }
  | { kind: "unreachable"; message: string };

const GATE = "as-gate";
const METER = "as-meter";
const GATED_PAGES: Page[] = ["search", "watch", "channel", "playlist"];

let view: View = { kind: "loading" };
let page: Page = "other";
let broken = false;
let hold: Hold = null;
let error = "";
let busy = false;
let wake: number | undefined;
const listeners: (() => void)[] = [];

/** Whether the gate is up. Nothing plays behind it. */
export function gated(): boolean {
  if (!GATED_PAGES.includes(page)) return false;
  if (broken || view.kind !== "status") return true;
  return page === "watch" ? hold !== null : view.status.state !== "open";
}

const watchers: (() => void)[] = [];

/** Called whenever what we know from the server changes. */
export function onUpdate(listener: () => void): void {
  watchers.push(listener);
}

/** The latest status, once the server has answered. */
export const status = () => (view.kind === "status" ? view.status : null);

/** Whether this browser still has to pair, and the code waiting for approval if it has started. */
export const pairing = () => (view.kind === "unpaired" ? { code: view.code, error } : null);

export const startPairing = () => act(pair);

/** Called whenever the gate goes up or down. */
export function onChange(listener: () => void): void {
  listeners.push(listener);
}

export function setPage(to: Page): void {
  page = to;
  broken = false;
  draw();
  void refresh();
}

/** A watch page where the video can't be found can't be measured, so it's blocked. */
export function setBroken(to: boolean): void {
  if (broken === to) return;
  broken = to;
  draw();
}

/** What the watch page's video is held for, from its check-ins. */
export function setHold(to: Hold): void {
  if (hold === to) return;
  hold = to;
  draw();
}

/** A check-in's answer is as fresh as a status request. */
export function update(status: Status): void {
  set({ kind: "status", status });
}

export function fail(failure: Failure): void {
  if (failure.kind === "unpaired") set(view.kind === "unpaired" ? view : { kind: "unpaired" });
  else if (failure.kind === "unreachable") set({ kind: "unreachable", message: failure.message });
  else error = failure.message;
  draw();
  for (const watcher of watchers) watcher();
}

export async function refresh(): Promise<void> {
  if (view.kind === "unpaired" && view.code) return void (await claim());
  take(await ask({ type: "status" }).catch(() => undefined));
}

function take(result: Result<Status> | undefined): void {
  if (!result) return fail({ ok: false, kind: "unreachable", message: "The extension was reloaded. Reload this page." });
  if (result.ok) update(result.value);
  else fail(result);
}

function set(to: View): void {
  view = to;
  error = "";
  clearTimeout(wake);
  // Look again when something is due to change: the next session opening, the day resetting,
  // an approval arriving, the server coming back.
  let inSeconds = 60;
  if (to.kind === "status") {
    const next = to.status.state === "gap" ? to.status.next_session_at : to.status.state === "no_time" ? to.status.resets_at : null;
    inSeconds = next ? Math.max(next - to.status.now + 1, 1) : 300;
  } else if (to.kind === "unpaired" && to.code) inSeconds = 3;
  else if (to.kind === "unreachable") inSeconds = 15;
  wake = setTimeout(() => void refresh(), Math.min(inSeconds, 3600) * 1000);
  draw();
  for (const watcher of watchers) watcher();
}

async function pair(): Promise<void> {
  const started = await ask({ type: "pair" });
  if (started.ok) set({ kind: "unpaired", code: started.value.code });
  else fail(started);
}

async function claim(): Promise<void> {
  const result = await ask({ type: "claim" });
  if (!result.ok) {
    // The code expired or was turned down.
    set({ kind: "unpaired" });
    error = result.message;
    draw();
  } else if (result.value.paired) {
    view = { kind: "loading" };
    await refresh();
  } else set(view);
}

async function startSession(videos: number): Promise<void> {
  take(await ask({ type: "session", videos }));
}

/** One step at a time: a second click while the first is on its way does nothing. */
async function act(action: () => Promise<void>): Promise<void> {
  if (busy) return;
  busy = true;
  try {
    await action();
  } finally {
    busy = false;
  }
}

type Panel = { title: string; lines?: string[]; code?: string; buttons?: { label: string; action: () => Promise<void> }[] };

function panel(): Panel {
  if (view.kind === "loading") return { title: "Loading…" };
  if (view.kind === "unreachable") {
    return { title: "Can't reach anti-social", lines: [view.message], buttons: [{ label: "Try again", action: refresh }] };
  }
  if (view.kind === "unpaired") {
    if (view.code) {
      return { title: "Approve this browser", lines: ["Approve this code on the settings page, in the tab that just opened."], code: view.code };
    }
    return { title: "Pair this browser", lines: ["anti-social keeps your budget on its server. Pair this browser to watch."], buttons: [{ label: "Pair", action: pair }] };
  }
  const status = view.status;
  const left = `${minutesText(status.remaining_seconds)} left today`;
  if (broken) {
    return { title: "Can't find the video", lines: ["YouTube may have changed its page. anti-social can't measure this video, so it won't play it."] };
  }
  if (page === "watch" && hold === "checking") return { title: "Checking in…" };
  switch (status.state) {
    case "choose":
      return {
        title: "How many videos?",
        lines: [left],
        buttons: status.session_choices.map((n) => ({ label: String(n), action: () => startSession(n) })),
      };
    case "gap":
      return { title: "Session over", lines: [status.next_session_at ? `The next one opens at ${timeOfDay(status.next_session_at)}` : "", left] };
    case "no_time":
      return { title: "No time left today", lines: [`Your time resets at ${timeOfDay(status.resets_at)}`] };
    case "open":
      return { title: "" };
  }
}

/** What's left, in a few words: `2h left`, or `2 videos · 2h` during a session. */
export function meterText(): string {
  if (view.kind !== "status") return view.kind === "unpaired" ? "not paired" : "";
  const { status } = view;
  const time = minutesText(status.remaining_seconds);
  return status.state === "open" && status.session ? `${videosText(status.session.videos_left)} · ${time}` : `${time} left`;
}

let drawn = "";
let wasGated = false;

/** Safe to call again and again: it only touches the page when something changed. */
export function draw(): void {
  if (!document.body) return;
  const up = gated();
  document.documentElement.toggleAttribute("data-as-gated", up);

  // The meter is in our bar (bar.ts).
  const meter = document.getElementById(METER);
  const text = meterText();
  if (meter && meter.textContent !== text) meter.textContent = text;

  const p = up ? panel() : null;
  const signature = JSON.stringify([p?.title, p?.lines, p?.code, p?.buttons?.map((b) => b.label), error]);
  let gate = document.getElementById(GATE);
  if (!p) gate?.remove();
  else if (!gate || signature !== drawn) {
    gate?.remove();
    gate = document.createElement("div");
    gate.id = GATE;
    gate.setAttribute("role", "dialog");
    gate.setAttribute("aria-modal", "true");
    gate.setAttribute("aria-labelledby", "as-gate-title");
    const box = gate.appendChild(Object.assign(document.createElement("div"), { className: "as-panel" }));
    box.append(Object.assign(document.createElement("h1"), { id: "as-gate-title", textContent: p.title }));
    for (const line of p.lines ?? []) if (line) box.append(Object.assign(document.createElement("p"), { textContent: line }));
    if (p.code) box.append(Object.assign(document.createElement("p"), { className: "as-code", textContent: p.code }));
    if (p.buttons?.length) {
      const row = box.appendChild(Object.assign(document.createElement("div"), { className: "as-row" }));
      for (const { label, action } of p.buttons) {
        const button = Object.assign(document.createElement("button"), { type: "button", textContent: label });
        button.addEventListener("click", () => void act(action));
        row.append(button);
      }
    }
    if (error) box.append(Object.assign(document.createElement("p"), { className: "as-problem", textContent: error }));
    // Keys typed at the gate stay there, and don't reach YouTube's shortcuts (k and space play).
    for (const type of ["keydown", "keyup", "keypress"]) gate.addEventListener(type, (event) => event.stopPropagation());
    document.body.append(gate);
    box.querySelector("button")?.focus();
  }
  drawn = signature;

  if (up !== wasGated) {
    wasGated = up;
    for (const listener of listeners) listener();
  }
}

document.addEventListener("visibilitychange", () => {
  if (!document.hidden) void refresh();
});
