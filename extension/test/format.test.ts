import { expect, test } from "vitest";
import { clock, dayText, minutesText, videosText } from "../src/format";

test.each([
  [0, "0m"],
  [1, "1m"],
  [90, "2m"],
  [3600, "1h"],
  [3660, "1h 1m"],
  [7200, "2h"],
])("%d seconds is %s", (seconds, text) => {
  expect(minutesText(seconds)).toBe(text);
});

test("videos are counted in words", () => {
  expect(videosText(1)).toBe("1 video");
  expect(videosText(2)).toBe("2 videos");
});

test.each([
  [0, "0:00"],
  [62, "1:02"],
  [3723, "1:02:03"],
])("a video of %d seconds is %s long", (seconds, text) => {
  expect(clock(seconds)).toBe(text);
});

test("days are named, and today is Today", () => {
  expect(dayText("2026-11-10", "2026-11-10")).toBe("Today");
  expect(dayText("2026-11-09", "2026-11-10")).toBe("Mon 9 Nov");
});
