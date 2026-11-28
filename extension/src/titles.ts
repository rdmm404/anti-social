/**
 * Strip the clickbait from a title. The same rules as cleanTitle in
 * tv/core/.../Branding.kt, which the Android apps use. Keep the two in step.
 */

const baitTags =
  /[\[(]\s*(must watch|gone wrong|shocking|insane|not clickbait|emotional|you won'?t believe)[^\])]*[\])]/gi;

// Symbols, formatting characters, and everything outside the basic plane (most emoji).
const dropped = /[\p{So}\p{Sk}\p{Cf}]|[\u{10000}-\u{10FFFF}]/gu;

const count = (text: string, pattern: RegExp) => text.match(pattern)?.length ?? 0;

export function cleanTitle(title: string): string {
  let text = title.replace(dropped, "");
  text = text.replace(baitTags, "");
  text = text.replace(/(^|\s)#\w+/g, " ");
  text = text.replace(/!+/g, "");
  text = text.replace(/\?+/g, "?");
  text = text.replace(/\.{4,}/g, "...");
  const words = text.split(/\s+/).filter(Boolean);

  const letters = count(text, /\p{L}/gu);
  const mostlyCaps = letters > 3 && count(text, /\p{Lu}/gu) / letters > 0.7;

  const tame = (word: string) => {
    const bare = word.replace(/[^\p{L}\p{Nd}_]/gu, "");
    const shouted = /\p{L}/u.test(bare) && !/\p{Ll}/u.test(bare);
    return shouted && (mostlyCaps || bare.length > 4) ? word.toLowerCase() : word;
  };

  const result = words.map(tame).join(" ").replace(/^[ \-|:]+|[ \-|:]+$/g, "");
  if (!result) return title.trim();
  // Leave words like "iPhone" alone: only capitalize a first word that's all lowercase.
  const first = result.split(" ")[0] ?? "";
  const lowercaseWord = /\p{L}/u.test(first) && !/\p{Lu}/u.test(first);
  return lowercaseWord ? result.charAt(0).toUpperCase() + result.slice(1) : result;
}

/** The frame from the middle of a video. YouTube generates it, so it can't be a chosen thumbnail. */
export const frameUrl = (videoId: string) => `https://i.ytimg.com/vi/${videoId}/hq2.jpg`;
