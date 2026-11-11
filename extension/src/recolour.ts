/**
 * YouTube keeps its colours in CSS variables on <html>, most under names that change with every
 * release. So this goes by value: any variable holding one of YouTube's dark-theme colours gets
 * ours instead. A renamed variable is picked up by itself; a new shade needs a line here.
 */
const SWAPS: Record<string, string> = {
  // Page and surfaces.
  "#0f0f0f": "var(--as-bg)",
  "rgb(15,15,15)": "var(--as-bg)",
  "#181818": "var(--as-surface)",
  "#1f1f1f": "var(--as-surface)",
  "#212121": "var(--as-surface)",
  "#222": "var(--as-surface)",
  "#272727": "var(--as-surface)",
  "#282828": "var(--as-surface)",
  "#303030": "var(--as-surface2)",
  "#383838": "var(--as-surface2)",
  "#3f3f3f": "var(--as-surface2)",
  // Translucent white washes become flat surfaces.
  "rgba(255,255,255,0.05)": "var(--as-surface)",
  "rgba(255,255,255,0.1)": "var(--as-surface2)",
  "rgba(255,255,255,0.15)": "var(--as-surface2)",
  "rgba(255,255,255,0.2)": "#45475a",
  "rgba(255,255,255,0.3)": "#585b70",
  // Text.
  "#f1f1f1": "var(--as-fg)",
  "#aaa": "var(--as-muted)",
  "#aaaaaa": "var(--as-muted)",
  "#717171": "#7f849c",
  // Links and calls to action.
  "#3ea6ff": "var(--as-accent)",
  "#65b8ff": "#cba6f7",
  "#263850": "var(--as-surface2)",
};

const STYLE_ID = "as-recolour";
const swapped = new Map<string, string>();
/** Variables that held a translucent white, with what they held. */
const washes = new Map<string, string>();
let sheetsSeen = -1;

/** Cheap to call often: it only looks again when a stylesheet has arrived. */
export function recolour(): void {
  // YouTube picks light or dark from this attribute. The swaps are for its dark theme.
  if (!document.documentElement.hasAttribute("dark")) document.documentElement.setAttribute("dark", "");

  if (document.styleSheets.length === sheetsSeen) return;
  sheetsSeen = document.styleSheets.length;

  const computed = getComputedStyle(document.documentElement);
  let found = false;
  for (const name of computed) {
    if (!name.startsWith("--") || name.startsWith("--as-") || swapped.has(name)) continue;
    const theirs = computed.getPropertyValue(name).replace(/\s+/g, "").toLowerCase();
    const ours = SWAPS[theirs];
    if (!ours) continue;
    swapped.set(name, ours);
    if (theirs.startsWith("rgba(255,255,255")) washes.set(name, theirs);
    found = true;
  }
  if (!found) return;

  let style = document.getElementById(STYLE_ID);
  if (!style) {
    style = document.createElement("style");
    style.id = STYLE_ID;
    document.documentElement.append(style);
  }
  const rule = (map: Map<string, string>) => [...map].map(([name, value]) => `${name}:${value} !important`).join(";");
  // The player draws its washes over the video and over its own icons, so there they stay see-through.
  style.textContent = `html:root{${rule(swapped)}}html:root .html5-video-player{${rule(washes)}}`;
}
