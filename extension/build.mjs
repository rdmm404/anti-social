// Builds the unpacked extension into dist/. `--watch` rebuilds on change.
import { cp, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import * as esbuild from "esbuild";

const watch = process.argv.includes("--watch");
const out = "dist";

// The server is baked in, as in the Android apps: an unpacked extension is built per person.
// A baked token skips pairing; it's for verification runs.
const server = (process.env.ANTI_SOCIAL_SERVER_URL ?? "").replace(/\/+$/, "");
if (!/^https?:\/\/[^/]+$/.test(server)) {
  console.error("Set ANTI_SOCIAL_SERVER_URL to the anti-social server, e.g. https://api.example.org");
  process.exit(1);
}
const token = process.env.ANTI_SOCIAL_DEVICE_TOKEN ?? "";

await rm(out, { recursive: true, force: true });
await mkdir(`${out}/fonts`, { recursive: true });
const manifest = JSON.parse(await readFile("manifest.json", "utf8"));
manifest.host_permissions.push(`${server}/*`);
await writeFile(`${out}/manifest.json`, JSON.stringify(manifest, null, 2));
await cp("rules.json", `${out}/rules.json`);
await cp("css/fonts.css", `${out}/fonts.css`);
// One copy of the fonts in the repo: the settings page's.
const fonts = "../server/internal/web/static";
for (const file of ["jetbrains-mono-latin-400-normal.woff2", "jetbrains-mono-latin-700-normal.woff2", "jetbrains-mono.LICENSE"]) {
  await cp(`${fonts}/${file}`, `${out}/fonts/${file}`);
}

const options = {
  entryPoints: { content: "src/content.ts", background: "src/background.ts", inpage: "src/inpage.ts", page: "css/page.css" },
  define: { SERVER: JSON.stringify(server), BAKED_TOKEN: JSON.stringify(token) },
  outdir: out,
  bundle: true,
  format: "iife",
  target: "chrome120",
  logLevel: "info",
};

if (watch) {
  const context = await esbuild.context(options);
  await context.watch();
} else {
  await esbuild.build(options);
}
