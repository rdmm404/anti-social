import { expect, test } from "vitest";
import type { Checkin, CheckinReply, Result, Status } from "../src/messages";
import { holdOf, Watch, WatchedStretches } from "../src/watch";

test("steps forward are watching; seeks, pauses and stalls aren't", () => {
  const s = new WatchedStretches();
  s.observe(10, true);
  s.observe(11, true);
  s.observe(12, true);
  s.observe(300, true); // A seek.
  s.observe(301, true);
  s.observe(301, true); // A stall.
  s.observe(302, false); // Paused.
  expect(s.take()).toEqual([
    [10, 12],
    [300, 301],
  ]);
  expect(s.isEmpty).toBe(true);
});

test("a second watched over twice is one stretch", () => {
  const s = new WatchedStretches();
  s.add(0, 10);
  s.add(5, 15);
  s.add(30, 40);
  s.add(15, 20);
  expect(s.take()).toEqual([
    [0, 20],
    [30, 40],
  ]);
});

test("losing track starts fresh", () => {
  const s = new WatchedStretches();
  s.observe(10, true);
  s.lostTrack();
  s.observe(11, true);
  expect(s.isEmpty).toBe(true);
});

const status = (over: Partial<Status> = {}): Status => ({
  budget_seconds: 7200,
  used_seconds: 0,
  remaining_seconds: 7200,
  can_watch: true,
  resets_at: 0,
  state: "open",
  session_choices: [1, 2, 3],
  sample_seconds: 60,
  checkin_seconds: 15,
  now: 1000,
  ...over,
});

function harness(answer: () => Result<CheckinReply>) {
  let clock = 0;
  const sent: Checkin[] = [];
  const watch = new Watch(
    async (checkin) => {
      sent.push(checkin);
      return answer();
    },
    () => ({ id: "dQw4w9WgXcQ", title: "A title", channel: "A channel" }),
    () => clock,
  );
  return { watch, sent, advance: (ms: number) => (clock += ms) };
}

const allowed = (): Result<CheckinReply> => ({
  ok: true,
  value: { allowed: true, expires_at: 1045, status: status() },
});

test("an allowed check-in covers playing until its expiry, by this machine's clock", async () => {
  const h = harness(allowed);
  expect(h.watch.mayPlay()).toBe(false);
  expect(h.watch.due()).toBe(true);

  expect((await h.watch.checkIn()).kind).toBe("allowed");
  expect(h.watch.mayPlay()).toBe(true);
  expect(h.watch.due()).toBe(false);

  h.advance(15_000);
  expect(h.watch.due()).toBe(true);
  h.advance(29_999);
  expect(h.watch.mayPlay()).toBe(true);
  h.advance(1);
  expect(h.watch.mayPlay()).toBe(false);
});

test("a check-in reports what was watched, once", async () => {
  const h = harness(allowed);
  h.watch.stretches.add(0, 12);
  await h.watch.checkIn();
  h.advance(15_000);
  await h.watch.checkIn();
  expect(h.sent.map((c) => c.watched)).toEqual([[[0, 12]], []]);
  expect(h.sent[0]).toMatchObject({ video_id: "dQw4w9WgXcQ", title: "A title", channel: "A channel" });
});

test("a refusal stops playing at once", async () => {
  let reply = allowed();
  const h = harness(() => reply);
  await h.watch.checkIn();
  reply = { ok: true, value: { allowed: false, reason: "out_of_time", expires_at: 1000, status: status({ state: "no_time" }) } };
  h.advance(15_000);
  const verdict = await h.watch.checkIn();
  expect(verdict).toMatchObject({ kind: "refused", status: { state: "no_time" } });
  expect(h.watch.mayPlay()).toBe(false);
});

test("an unreachable server keeps the last expiry and the unreported stretches", async () => {
  let reply = allowed();
  const h = harness(() => reply);
  await h.watch.checkIn();
  reply = { ok: false, kind: "unreachable", message: "Can't reach the anti-social server." };
  h.watch.stretches.add(0, 15);
  h.advance(15_000);
  expect((await h.watch.checkIn()).kind).toBe("unreachable");
  expect(h.watch.mayPlay()).toBe(true);
  expect(h.watch.stretches.isEmpty).toBe(false);
  h.advance(30_000);
  expect(h.watch.mayPlay()).toBe(false);
});

test("an unpaired browser stops at once", async () => {
  let reply = allowed();
  const h = harness(() => reply);
  await h.watch.checkIn();
  reply = { ok: false, kind: "unpaired", message: "Pair this browser." };
  h.advance(15_000);
  expect((await h.watch.checkIn()).kind).toBe("unpaired");
  expect(h.watch.mayPlay()).toBe(false);
});

test("asking again makes the next check-in due at once", async () => {
  const h = harness(allowed);
  await h.watch.checkIn();
  expect(h.watch.due()).toBe(false);
  h.watch.askAgain();
  expect(h.watch.due()).toBe(true);
});

test("a watch page goes by its video's check-ins, not the session", () => {
  // The last video of a session, or one that took a slot earlier today: allowed, so no gate.
  expect(holdOf("allowed", "gap")).toBe(null);
  expect(holdOf("allowed", "choose")).toBe(null);
  // With a session open nothing is asked until the video plays.
  expect(holdOf("unknown", "open")).toBe(null);
  // With none, the server is asked whether this video may play anyway.
  expect(holdOf("unknown", "gap")).toBe("checking");
  expect(holdOf("unknown", "choose")).toBe("checking");
  expect(holdOf("unknown", "no_time")).toBe("checking");
  expect(holdOf("unknown", undefined)).toBe(null);
  expect(holdOf("refused", "gap")).toBe("refused");
  expect(holdOf("refused", "no_time")).toBe("refused");
  // Refused, then a session opened from the gate: ask again.
  expect(holdOf("refused", "open")).toBe("checking");
});
