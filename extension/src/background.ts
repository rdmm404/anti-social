import type { Checkin, CheckinReply, Failure, Pairing, Pause, Request, Result, Status } from "./messages";

/**
 * Every call to the anti-social server goes through here: the page can't make them, because
 * the server allows no other origin. Also keeps the device token, and one tab playing at a time.
 */

/** Baked in at build time (build.mjs), as the Android apps bake theirs. */
declare const SERVER: string;
declare const BAKED_TOKEN: string;

const UNREACHABLE: Failure = { ok: false, kind: "unreachable", message: "Can't reach the anti-social server." };
const UNPAIRED: Failure = { ok: false, kind: "unpaired", message: "This browser isn't paired." };

type Stored = { token?: string; pairing?: { code: string; secret: string } };
const stored = () => chrome.storage.local.get(["token", "pairing"]) as Promise<Stored>;
const token = async () => (await stored()).token ?? (BAKED_TOKEN || undefined);

async function call<T>(method: string, path: string, body?: unknown, auth = true): Promise<Result<T>> {
  const headers: Record<string, string> = {};
  if (auth) {
    const t = await token();
    if (!t) return UNPAIRED;
    headers.Authorization = `Bearer ${t}`;
  }
  if (body !== undefined) headers["Content-Type"] = "application/json";
  let response: Response;
  try {
    response = await fetch(SERVER + path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(20_000),
    });
  } catch {
    return UNREACHABLE;
  }
  if (response.status === 401) {
    // The server no longer knows this token. Pair again.
    await chrome.storage.local.remove("token");
    return UNPAIRED;
  }
  const json = await response.json().catch(() => null);
  if (!response.ok) {
    const message = json?.error?.message ?? `Request failed (${response.status})`;
    return { ok: false, kind: response.status >= 500 ? "unreachable" : "refused", message };
  }
  return { ok: true, value: json as T };
}

async function pair(): Promise<Result<Pairing>> {
  const started = await call<{ code: string; secret: string }>("POST", "/api/pairings", { name: "Chromium" }, false);
  if (!started.ok) return started;
  const { code, secret } = started.value;
  await chrome.storage.local.set({ pairing: { code, secret } });
  await chrome.tabs.create({ url: `${SERVER}/pair?code=${encodeURIComponent(code)}` });
  return { ok: true, value: { code } };
}

async function claim(tabId?: number): Promise<Result<{ paired: boolean }>> {
  const { pairing } = await stored();
  if (!pairing) return { ok: true, value: { paired: !!(await token()) } };
  const reply = await call<{ state: string; token?: string }>("POST", "/api/pairings/claim", { secret: pairing.secret }, false);
  if (!reply.ok) {
    // Refused means the pairing expired or was turned down. Start over.
    if (reply.kind === "refused") await chrome.storage.local.remove("pairing");
    return reply;
  }
  if (!reply.value.token) return { ok: true, value: { paired: false } };
  await chrome.storage.local.set({ token: reply.value.token });
  await chrome.storage.local.remove("pairing");
  // Back to the tab that asked, from the approval page.
  if (tabId !== undefined) await chrome.tabs.update(tabId, { active: true }).catch(() => {});
  return { ok: true, value: { paired: true } };
}

/** One tab plays at a time: a second tab can't double the watching behind one session. */
async function nowPlaying(tabId: number): Promise<void> {
  const { playingTab } = (await chrome.storage.session.get("playingTab")) as { playingTab?: number };
  await chrome.storage.session.set({ playingTab: tabId });
  if (playingTab !== undefined && playingTab !== tabId) {
    await chrome.tabs.sendMessage(playingTab, { type: "pause" } satisfies Pause).catch(() => {});
  }
}

function handle(request: Request, tabId?: number): Promise<unknown> {
  switch (request.type) {
    case "status":
      return call<Status>("GET", "/api/status");
    case "session":
      return call<Status>("POST", "/api/session", { videos: request.videos });
    case "checkin":
      return call<CheckinReply>("POST", "/api/checkins", request.checkin satisfies Checkin);
    case "pair":
      return pair();
    case "claim":
      return claim(tabId);
    case "api":
      if (!request.path.startsWith("/api/")) return Promise.resolve(UNREACHABLE);
      return call<unknown>(request.method, request.path, request.body);
    case "playing":
      return tabId === undefined ? Promise.resolve() : nowPlaying(tabId);
  }
}

chrome.runtime.onMessage.addListener((request: Request, sender, respond) => {
  handle(request, sender.tab?.id).then(respond, () => respond(UNREACHABLE));
  return true; // The answer comes later.
});
