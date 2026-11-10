/** How the clients word time and counts. The same as Format.kt in tv/core. */

/** 90 -> 2m, 3660 -> 1h 1m. Rounds up, so the last few seconds still show as a minute. */
export function minutesText(seconds: number): string {
  const minutes = Math.ceil(seconds / 60);
  if (minutes < 60) return `${minutes}m`;
  const rest = minutes % 60;
  const hours = Math.floor(minutes / 60);
  return rest > 0 ? `${hours}h ${rest}m` : `${hours}h`;
}

export const videosText = (count: number) => `${count} ${count === 1 ? "video" : "videos"}`;

/** A Unix time as the local time of day. */
export const timeOfDay = (unixSeconds: number) =>
  new Date(unixSeconds * 1000).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
