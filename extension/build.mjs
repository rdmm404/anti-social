// Builds the unpacked extension into dist/. `--watch` rebuilds on change.
import { cp, mkdir, rm } from "node:fs/promises";
import * as esbuild from "esbuild";

const watch = process.argv.includes("--watch");
const out = "dist";

await rm(out, { recursive: true, force: true });
await mkdir(`${out}/fonts`, { recursive: true });
await cp("manifest.json", `${out}/manifest.json`);
await cp("rules.json", `${out}/rules.json`);
await cp("css/fonts.css", `${out}/fonts.css`);
// One copy of the fonts in the repo: the settings page's.
const fonts = "../server/internal/web/static";
for (const file of ["jetbrains-mono-latin-400-normal.woff2", "jetbrains-mono-latin-700-normal.woff2", "jetbrains-mono.LICENSE"]) {
  await cp(`${fonts}/${file}`, `${out}/fonts/${file}`);
}

const options = {
  entryPoints: { content: "src/content.ts", page: "css/page.css" },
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
