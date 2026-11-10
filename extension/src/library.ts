import { ask, type Result } from "./messages";

/** The account's library and history, kept on our server. Field names are the server's. */

export type Subscription = { channel_id: string; name: string };
export type PlaylistSummary = { id: number; name: string; count: number };
export type Item = { id: string; title: string; channel: string; duration?: number | null };
export type Playlist = { id: number; name: string; items: Item[] };
export type WatchedVideo = { day: string; video_id: string; title: string; channel: string; watched_seconds: number };
export type DayTotal = { day: string; watched_seconds: number };

const call = <T>(method: "GET" | "POST" | "DELETE", path: string, body?: unknown) =>
  ask({ type: "api", method, path, body }) as Promise<Result<T>>;

const pick = async <T, K extends keyof T>(result: Promise<Result<T>>, key: K): Promise<Result<T[K]>> => {
  const r = await result;
  return r.ok ? { ok: true, value: r.value[key] } : r;
};

export const subscriptions = () => pick(call<{ subscriptions: Subscription[] }>("GET", "/api/subscriptions"), "subscriptions");
export const subscribe = (sub: Subscription) => call<null>("POST", "/api/subscriptions", sub);
export const unsubscribe = (channelId: string) => call<null>("DELETE", `/api/subscriptions/${encodeURIComponent(channelId)}`);

export const playlists = () => pick(call<{ playlists: PlaylistSummary[] }>("GET", "/api/playlists"), "playlists");
export const playlist = (id: number) => call<Playlist>("GET", `/api/playlists/${id}`);
export const createPlaylist = (name: string) => pick(call<{ id: number }>("POST", "/api/playlists", { name }), "id");
export const deletePlaylist = (id: number) => call<null>("DELETE", `/api/playlists/${id}`);
export const addToPlaylist = (id: number, item: Item) => call<null>("POST", `/api/playlists/${id}/items`, item);
export const removeFromPlaylist = (id: number, videoId: string) =>
  call<null>("DELETE", `/api/playlists/${id}/items/${encodeURIComponent(videoId)}`);

/** The last seven budget days' totals, newest first. */
export const days = () => pick(call<{ days: DayTotal[] }>("GET", "/api/history"), "days");
/** Watched videos, newest first, fifty at a time. A video appears once per day watched. */
export const watched = (offset: number) => pick(call<{ videos: WatchedVideo[] }>("GET", `/api/history/videos?offset=${offset}`), "videos");
export const WATCHED_PAGE = 50;

/** Where a subscription's channel lives on youtube.com. */
export const channelPath = (channelId: string) => (channelId.startsWith("@") ? `/${channelId}/videos` : `/channel/${channelId}/videos`);
