import { expect, test } from "vitest";
import { rewritten, route, searchTarget } from "../src/routes";

test.each([
  ["/", "home"],
  ["/results?search_query=rust", "search"],
  ["/watch?v=dQw4w9WgXcQ", "watch"],
  ["/watch?v=dQw4w9WgXcQ&list=PL123", "watch"],
  ["/@veritasium", "channel"],
  ["/@veritasium/videos", "channel"],
  ["/channel/UCHnyfMqiRRG1u-2MsSQLbXA", "channel"],
  ["/playlist?list=PL1234567890", "playlist"],
  ["/redirect?q=https://example.com", "other"],
])("%s is the %s page", (path, page) => {
  expect(route(path)).toEqual({ page });
});

test.each([
  ["/shorts/dQw4w9WgXcQ", "/watch?v=dQw4w9WgXcQ"],
  ["/live/dQw4w9WgXcQ?t=90", "/watch?v=dQw4w9WgXcQ&t=90"],
  ["/embed/dQw4w9WgXcQ?start=30", "/watch?v=dQw4w9WgXcQ&t=30"],
  ["/shorts", "/"],
  ["/shorts/", "/"],
  ["/feed/trending", "/"],
  ["/feed/subscriptions", "/"],
  ["/gaming", "/"],
  ["/hashtag/viral", "/"],
  ["/watch", "/"],
  ["/results", "/"],
])("%s goes to %s", (path, redirect) => {
  expect(route(path)).toEqual({ redirect });
});

test("links to kept pages and other sites are left alone", () => {
  expect(rewritten("/watch?v=dQw4w9WgXcQ")).toBeNull();
  expect(rewritten("https://example.com/shorts/dQw4w9WgXcQ")).toBeNull();
  expect(rewritten("/shorts/dQw4w9WgXcQ")).toBe("/watch?v=dQw4w9WgXcQ");
  expect(rewritten("https://www.youtube.com/feed/trending")).toBe("/");
});

test.each([
  ["rust async", "/results?search_query=rust%20async"],
  ["https://youtu.be/dQw4w9WgXcQ", "/watch?v=dQw4w9WgXcQ"],
  ["https://youtu.be/dQw4w9WgXcQ?t=42", "/watch?v=dQw4w9WgXcQ&t=42"],
  ["youtube.com/shorts/dQw4w9WgXcQ", "/watch?v=dQw4w9WgXcQ"],
  ["https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10s", "/watch?v=dQw4w9WgXcQ&t=10s"],
  ["https://www.youtube.com/@veritasium", "/@veritasium"],
  ["https://www.youtube.com/feed/trending", "/results?search_query=https%3A%2F%2Fwww.youtube.com%2Ffeed%2Ftrending"],
])("searching for %s goes to %s", (text, target) => {
  expect(searchTarget(text)).toBe(target);
});

test("an empty search goes nowhere", () => {
  expect(searchTarget("   ")).toBeNull();
});
