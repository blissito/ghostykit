// `dist/loader.js`: el cascarón de una línea (`src/loader.ts`). Sin dependencias: el chat vive en el iframe.
import { build } from "esbuild";
import { readFileSync, statSync } from "node:fs";
import { gzipSync } from "node:zlib";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const pkg = join(dirname(fileURLToPath(import.meta.url)), "..");
const { version } = JSON.parse(readFileSync(join(pkg, "package.json"), "utf8"));
const out = join(pkg, "dist/loader.js");
await build({
  entryPoints: [join(pkg, "src/loader.ts")],
  outfile: out,
  bundle: true,
  format: "iife",
  target: "es2019",
  platform: "browser",
  minify: true,
  legalComments: "none",
  define: { __GHOSTYKIT_VERSION__: JSON.stringify(version) },
  banner: { js: `/* ghostykit ${version} — loader · MIT · https://github.com/blissito/ghostykit */` },
  logLevel: "warning",
});
const raw = readFileSync(out);
console.log(`loader.js ${statSync(out).size} B · ${gzipSync(raw).length} B gzip`);
