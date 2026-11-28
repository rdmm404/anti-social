/** What the server says and what the page asks the background worker. Field names are the server's. */

export type SessionState = "open" | "choose" | "gap" | "no_time";

/** Where the account stands. Times are Unix seconds. */
export type Status = {
  budget_seconds: number;
  used_seconds: number;
  remaining_seconds: number;
  can_watch: boolean;
  resets_at: number;
  state: SessionState;
  session?: { videos_left: number; samples_left: number } | null;
  next_session_at?: number | null;
  session_choices: number[];
  sample_seconds: number;
  checkin_seconds?: number;
  now: number;
};

/** A stretch of a video, in seconds from its start. */
export type Stretch = [number, number];

export type Checkin = { video_id: string; title: string; channel: string; watched: Stretch[] };

export type CheckinReply = {
  allowed: boolean;
  /** Why not: "out_of_time" or "no_session". */
  reason?: string | null;
  /** Unix seconds, by the server's clock. */
  expires_at: number;
  status: Status;
};

export type Failure = {
  ok: false;
  /** unpaired: no token, or the server no longer knows it. refused: the server said no; the message says why. */
  kind: "unpaired" | "unreachable" | "refused";
  message: string;
};
export type Result<T> = { ok: true; value: T } | Failure;

/** A pairing in progress: the code to approve on the settings page. */
export type Pairing = { code: string };

export type Request =
  | { type: "status" }
  | { type: "session"; videos: number }
  | { type: "checkin"; checkin: Checkin }
  /** Start pairing and open the approval page. */
  | { type: "pair" }
  /** Ask whether the pairing was approved. `paired` is true once this browser has its token. */
  | { type: "claim" }
  /** This tab started playing. Every other tab is told to pause. */
  | { type: "playing" }
  /** Any other call to the server's API, as this device. library.ts has the typed ones. */
  | { type: "api"; method: "GET" | "POST" | "DELETE"; path: string; body?: unknown };

export type Reply<R extends Request> = R extends { type: "status" | "session" }
  ? Result<Status>
  : R extends { type: "checkin" }
    ? Result<CheckinReply>
    : R extends { type: "pair" }
      ? Result<Pairing>
      : R extends { type: "claim" }
        ? Result<{ paired: boolean }>
        : R extends { type: "api" }
          ? Result<unknown>
          : void;

/** Sent by the background worker to a tab that should stop playing. */
export type Pause = { type: "pause" };

/** What every call answers once the extension was reloaded under an open tab: this page's script is cut off. */
export const RELOADED: Failure = { ok: false, kind: "unreachable", message: "The extension was reloaded. Reload this page." };

export async function ask<R extends Request>(request: R): Promise<Reply<R>> {
  try {
    return await chrome.runtime.sendMessage(request);
  } catch {
    return RELOADED as Reply<R>;
  }
}
