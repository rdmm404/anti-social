import { expect, test } from "vitest";
import { cleanTitle } from "../src/titles";

// The same cases as TitleTest in tv/core/src/commonTest/.../CoreTest.kt.
const cases: [string, string][] = [
  ["I BUILT A HOUSE IN 24 HOURS!!! 😱🔥", "I built a house in 24 hours"],
  ["Why NASA is great (MUST WATCH)", "Why NASA is great"],
  ["What happened??? #shorts #viral", "What happened?"],
  ["how the CPU works", "How the CPU works"],
  ["iPhone Duo Review", "iPhone Duo Review"],
  ["🔥🔥🔥", "🔥🔥🔥"],
];

test.each(cases)("%s", (raw, expected) => {
  expect(cleanTitle(raw)).toBe(expected);
});

test.each(cases)("cleaning %s twice changes nothing more", (raw) => {
  const once = cleanTitle(raw);
  expect(cleanTitle(once)).toBe(once);
});
