import type { Checkin, CheckinReply, Result, SessionState, Status, Stretch } from "./messages";

/**
 * The stretches of a video that played since they were last taken, merged. Positions come from
 * polling the player: a step forward of a moment is watching, anything else (a seek, a pause,
 * a stall) only moves the starting point. A port of WatchedStretches in tv/core/.../Watch.kt.
 */
export class WatchedStretches {
  private merged: Stretch[] = [];
  private last: number | null = null;

  constructor(private readonly maxStepSeconds = 3) {}

  get isEmpty(): boolean {
    return this.merged.length === 0;
  }

  observe(positionSeconds: number, playing: boolean): void {
    const previous = this.last;
    this.last = positionSeconds;
    if (!playing || previous === null) return;
    const step = positionSeconds - previous;
    if (step > 0 && step <= this.maxStepSeconds) this.add(previous, positionSeconds);
  }

  /** Forget the last position, so the next observation starts fresh, as after a seek. */
  lostTrack(): void {
    this.last = null;
  }

  add(start: number, end: number): void {
    if (end <= start) return;
    let lo = start;
    let hi = end;
    this.merged = this.merged.filter(([s, e]) => {
      if (e < lo || s > hi) return true;
      lo = Math.min(lo, s);
      hi = Math.max(hi, e);
      return false;
    });
    this.merged.push([lo, hi]);
    this.merged.sort((a, b) => a[0] - b[0]);
  }

  take(): Stretch[] {
    const taken = this.merged;
    this.merged = [];
    return taken;
  }

  /** Return stretches a failed check-in couldn't report, so the next one does. */
  putBack(stretches: Stretch[]): void {
    for (const [start, end] of stretches) this.add(start, end);
  }
}

/** Whether playback may go on, from the latest check-in. */
export type Verdict =
  /** Nothing asked yet. */
  | { kind: "unknown" }
  | { kind: "allowed"; status: Status }
  /** The server said stop. The status says why and what happens next. */
  | { kind: "refused"; status: Status }
  /** The server couldn't be asked. Playback goes on until the last expiry. */
  | { kind: "unreachable"; message: string }
  | { kind: "unpaired" };

export type Details = { id: string; title: string; channel: string };

/**
 * What a watch page shows over its video. A video goes by its own check-ins, not the session:
 * the last video of a session plays to its end, and one that took a slot earlier today resumes.
 * So with no session open the server is asked first ("checking"), and only its refusal gates.
 */
export type Hold = "checking" | "refused" | null;

export function holdOf(verdict: Verdict["kind"], state: SessionState | undefined): Hold {
  // Refused, and a session has opened since: the answer is out of date.
  if (verdict === "refused") return state === "open" ? "checking" : "refused";
  if (verdict === "unknown" && state && state !== "open") return "checking";
  return null;
}

/**
 * Check-ins for one video (ADR 0001). Before it plays, and about every 15 seconds while it
 * does, the client reports what it watched; the server charges it and answers with an expiry.
 * Playback stops when the server refuses, or when the expiry passes without an answer.
 *
 * The expiry is measured on this machine's monotonic clock from when the check-in was sent, so
 * a wrong wall clock on either side can't stretch it. A port of Watch in tv/core/.../Watch.kt.
 */
export class Watch {
  readonly stretches = new WatchedStretches();
  verdict: Verdict = { kind: "unknown" };

  private allowedUntil = -Infinity;
  private lastAnswer: number | null = null;
  private everyMillis = 15_000;
  private inFlight = false;

  constructor(
    private readonly send: (checkin: Checkin) => Promise<Result<CheckinReply>>,
    private readonly details: () => Details,
    /** Monotonic milliseconds. */
    private readonly now: () => number = () => performance.now(),
  ) {}

  /** Whether the latest check-in still covers playing. */
  mayPlay(): boolean {
    return this.now() < this.allowedUntil;
  }

  /** Whether it's time to check in again. Never while one is still waiting for its answer. */
  due(): boolean {
    return !this.inFlight && (this.lastAnswer === null || this.now() - this.lastAnswer >= this.everyMillis);
  }

  /** Something changed that the last answer didn't know about, so the next check-in is due now. */
  askAgain(): void {
    this.lastAnswer = null;
  }

  /**
   * Report what was watched since the last check-in, and hear whether to go on. While one is
   * waiting for its answer, another call only returns the latest verdict.
   */
  async checkIn(): Promise<Verdict> {
    if (this.inFlight) return this.verdict;
    this.inFlight = true;
    try {
      return (this.verdict = await this.report());
    } finally {
      this.inFlight = false;
    }
  }

  private async report(): Promise<Verdict> {
    const sent = this.stretches.take();
    const sentAt = this.now();
    const { id, title, channel } = this.details();
    let result: Result<CheckinReply>;
    try {
      result = await this.send({ video_id: id, title, channel, watched: sent });
    } catch {
      // The extension was reloaded or the worker died mid-request.
      result = { ok: false, kind: "unreachable", message: "Can't reach the anti-social server." };
    }
    this.lastAnswer = sentAt;
    if (!result.ok) {
      this.stretches.putBack(sent);
      if (result.kind === "unpaired") {
        this.allowedUntil = -Infinity;
        return { kind: "unpaired" };
      }
      // Keep the last expiry: a moment offline shouldn't stop the video.
      return { kind: "unreachable", message: result.message };
    }
    const reply = result.value;
    this.everyMillis = Math.max(reply.status.checkin_seconds ?? 15, 5) * 1000;
    this.allowedUntil = reply.allowed ? sentAt + (reply.expires_at - reply.status.now) * 1000 : -Infinity;
    return reply.allowed ? { kind: "allowed", status: reply.status } : { kind: "refused", status: reply.status };
  }
}
