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

/** A video's length: 62 -> 1:02, 3723 -> 1:02:03. */
export function clock(seconds: number): string {
  const s = Math.max(0, Math.round(seconds));
  const two = (n: number) => String(n).padStart(2, "0");
  const hours = Math.floor(s / 3600);
  const minutes = Math.floor((s % 3600) / 60);
  return hours > 0 ? `${hours}:${two(minutes)}:${two(s % 60)}` : `${minutes}:${two(s % 60)}`;
}

/** A budget day ("2026-11-09") as "Mon 9 Nov", or "Today". */
export function dayText(day: string, today: string): string {
  if (day === today) return "Today";
  const [y, m, d] = day.split("-").map(Number);
  return new Date(y ?? 0, (m ?? 1) - 1, d ?? 1).toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short" });
}
