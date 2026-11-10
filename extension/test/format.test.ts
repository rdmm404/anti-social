import { expect, test } from "vitest";
import { minutesText, videosText } from "../src/format";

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
