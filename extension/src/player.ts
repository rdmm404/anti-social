import * as budget from "./budget";
import { ask, type Pause } from "./messages";
import { Watch, type Details } from "./watch";

/**
 * Check-ins on YouTube's own player. Twice a second it looks at the video element: what played
 * goes into the watch's stretches, and the video only keeps playing while a check-in covers it.
 */

type Current = {
  id: string;
  watch: Watch;
  since: number;
  /** We paused it, and will start it again once the server allows. */
  held: boolean;
  wasPlaying: boolean;
};

/** How long a watch page may go without a video element before it counts as broken. */
const MISSING_MS = 15_000;
/** How long to wait for the page to show the new video's title before checking in without it. */
const DETAILS_MS = 3_000;

let current: Current | null = null;

const videoElement = () => document.querySelector<HTMLVideoElement>("#movie_player video, video.html5-main-video");

function details(id: string): Details {
  // On a change of video YouTube keeps the old title on the page for a moment.
  const fresh = document.querySelector("ytd-watch-flexy")?.getAttribute("video-id") === id;
  const text = (selector: string) => (fresh ? (document.querySelector(selector)?.textContent?.trim() ?? "") : "");
  return {
    id,
    title: text("ytd-watch-metadata h1") || id,
    channel: text("ytd-watch-metadata ytd-channel-name a"),
  };
}

function finish(done: Current): void {
  // The last stretch, reported after the fact. The background worker outlives the page.
  if (!done.watch.stretches.isEmpty) void done.watch.checkIn();
}

async function checkIn(now: Current): Promise<void> {
  const verdict = await now.watch.checkIn();
  if (current !== now) return;
  switch (verdict.kind) {
    case "allowed":
    case "refused":
      budget.update(verdict.status);
      break;
    case "unpaired":
      budget.fail({ ok: false, kind: "unpaired", message: "" });
      break;
    case "unreachable":
      // Playing goes on until the last check-in runs out. Only then does it show.
      if (!now.watch.mayPlay()) budget.fail({ ok: false, kind: "unreachable", message: verdict.message });
      break;
  }
  tick();
}

function tick(): void {
  const page = document.documentElement.dataset.asPage;
  const id = page === "watch" ? new URL(location.href).searchParams.get("v") : null;
  if (current && current.id !== id) {
    finish(current);
    current = null;
  }
  if (!id) return;
  const now = (current ??= {
    id,
    watch: new Watch((checkin) => ask({ type: "checkin", checkin }), () => details(id)),
    since: performance.now(),
    held: false,
    wasPlaying: false,
  });

  const video = videoElement();
  if (!video) {
    if (performance.now() - now.since > MISSING_MS) budget.setBroken(true);
    return;
  }
  budget.setBroken(false);

  // An ad isn't the video: its time isn't reported, and it isn't ours to stop.
  if (video.closest(".html5-video-player")?.classList.contains("ad-showing")) {
    now.watch.stretches.lostTrack();
    return;
  }

  const playing = !video.paused && !video.ended && video.readyState > 2;
  now.watch.stretches.observe(video.currentTime, playing);

  const allowed = !budget.gated() && now.watch.mayPlay();
  if (!allowed && !video.paused) {
    video.pause();
    now.held = true;
  } else if (allowed && now.held) {
    now.held = false;
    void video.play().catch(() => {}); // The browser may want a click first.
  }

  if (allowed && playing && !now.wasPlaying) void ask({ type: "playing" }).catch(() => {});
  now.wasPlaying = allowed && playing;

  if (budget.gated() || !now.watch.due()) return;
  const waitingForTitle = details(id).title === id && performance.now() - now.since < DETAILS_MS;
  if ((now.held || playing || !now.watch.stretches.isEmpty) && !waitingForTitle) void checkIn(now);
}

export function startPlayer(): void {
  setInterval(tick, 500);
  // Don't let a frame play before the check: look the moment anything starts.
  document.addEventListener("play", tick, true);
  budget.onChange(tick);
  window.addEventListener("pagehide", () => {
    if (current) finish(current);
  });
  chrome.runtime.onMessage.addListener((message: Pause) => {
    if (message.type !== "pause") return;
    videoElement()?.pause();
    if (current) current.held = false;
  });
}
