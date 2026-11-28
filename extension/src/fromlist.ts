/**
 * Which of our playlists a video was opened from, so its watch page can offer the next one, as
 * the phone does. Kept in this tab's session storage: YouTube's own URL is left alone, and the
 * mark only counts for the video it was made for.
 */

const KEY = "as-from-list";

type Mark = { list: number; video: string };

export function markFromList(list: number, video: string): void {
  try {
    sessionStorage.setItem(KEY, JSON.stringify({ list, video } satisfies Mark));
  } catch {
    // Storage blocked: the watch page just won't offer a next video.
  }
}

/** The playlist this video was opened from, if it was. */
export function fromList(video: string): number | null {
  try {
    const mark = JSON.parse(sessionStorage.getItem(KEY) ?? "null") as Mark | null;
    return mark?.video === video && Number.isInteger(mark.list) ? mark.list : null;
  } catch {
    return null;
  }
}
