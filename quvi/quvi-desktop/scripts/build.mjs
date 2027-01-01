// Bundles the app into dist/: the main process (CommonJS, Node), the preloads (sandboxed — a single file each,
// requiring nothing but `electron`), and the local pages' scripts (IIFE) with their HTML and CSS.
// QUVI_SERVER_URL fixes the server the app opens (default https://quring.example).
// QUVI_PRODUCT_NAME and QUVI_APP_ICON are the name and the icon (a PNG) of a build delivered under another name.
// QUVI_DESKTOP_EXTENSION names the directory of a company-internal extension to build in (its manifest,
// scripts/extensionManifest.mts): its modules replace the shell's two empty seams, and its pages and preloads are bundled
// beside the shell's. The shell never names an extension; with none the build is the shell alone.
import { build } from "esbuild";
import { cpSync, existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { MANIFEST_FILE, parseManifest } from "./extensionManifest.mts";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const dist = join(root, "dist");
const server = new URL(process.env.QUVI_SERVER_URL || "https://quring.example").origin;

const icon = process.env.QUVI_APP_ICON ? resolve(process.env.QUVI_APP_ICON) : null;
if (icon && !existsSync(icon)) throw new Error(`QUVI_APP_ICON: ${icon} not found`);

rmSync(dist, { recursive: true, force: true });
mkdirSync(join(dist, "static"), { recursive: true });

const SHELL_PAGES = ["approval", "prompt", "login", "downloads", "message", "secret", "seal", "stepup", "workspace", "remote-picker", "pc-files", "pc-grant", "titlebar", "pc-look", "pc-camera", "pc-use-grant", "voice", "find", "tray-menu", "hands"];
const SHELL_PRELOADS = ["web", "local", "downloads", "workspace", "titlebar", "voice", "find", "trayMenu", "camera", "hands", "extension"];

let ext = null;
let extDir = null;
if (process.env.QUVI_DESKTOP_EXTENSION) {
  extDir = resolve(process.env.QUVI_DESKTOP_EXTENSION);
  const file = join(extDir, MANIFEST_FILE);
  if (!existsSync(file)) throw new Error(`QUVI_DESKTOP_EXTENSION: ${file} not found`);
  ext = parseManifest(JSON.parse(readFileSync(file, "utf8")), { pages: SHELL_PAGES, preloads: SHELL_PRELOADS });
  for (const p of [ext.main, ext.preload, ...Object.values(ext.pages), ...Object.values(ext.preloads), ext.static]) {
    if (p && !existsSync(join(extDir, p))) throw new Error(`${MANIFEST_FILE}: ${p} not found`);
  }
}
const inExt = (p) => join(extDir, p);

/** Makes `import "./<name>"` from the shell resolve to the extension's module instead of the shell's empty one. */
const swap = (shellFile, replacement) => ({
  name: `swap-${shellFile}`,
  setup(b) {
    const name = shellFile.replace(/\.ts$/, "");
    b.onResolve({ filter: new RegExp(`/${name.split("/").pop()}$`) }, (a) => {
      if (a.kind === "entry-point" || !a.resolveDir) return undefined;
      return resolve(a.resolveDir, a.path) === join(root, name) ? { path: replacement } : undefined;
    });
  },
});

const common = { bundle: true, sourcemap: "linked", logLevel: "warning", tsconfig: join(root, "tsconfig.json"), target: "es2023" };

await Promise.all([
  build({
    ...common,
    entryPoints: [join(root, "src/main/main.ts")],
    outfile: join(dist, "main.js"),
    platform: "node",
    format: "cjs",
    // ssh2 runs from node_modules: it looks for its optional native helpers by path at run time, which a bundle cannot carry.
    external: ["electron", "electron-updater", "ssh2", ...(ext?.external ?? [])],
    define: {
      __QUVI_SERVER_URL__: JSON.stringify(server),
      __QUVI_PRODUCT_NAME__: JSON.stringify(process.env.QUVI_PRODUCT_NAME ?? ""),
      __QUVI_OWN_ICON__: String(icon !== null),
    },
    plugins: ext?.main ? [swap("src/main/extensions.ts", inExt(ext.main))] : [],
  }),
  build({
    ...common,
    entryPoints: [
      ...["web", "local", "downloads", "workspace", "titlebar", "voice", "find", "trayMenu", "camera", "hands"].map((p) => ({ in: join(root, `src/preload/${p}.ts`), out: p })),
      ...Object.entries(ext?.preloads ?? {}).map(([name, p]) => ({ in: inExt(p), out: name })),
    ],
    outdir: join(dist, "preload"),
    platform: "browser",
    format: "cjs",
    external: ["electron"],
    plugins: ext?.preload ? [swap("src/preload/extension.ts", inExt(ext.preload))] : [],
  }),
  build({
    ...common,
    entryPoints: [
      ...SHELL_PAGES.map((p) => ({ in: join(root, `src/renderer/${p}.ts`), out: p })),
      ...Object.entries(ext?.pages ?? {}).map(([name, p]) => ({ in: inExt(p), out: name })),
    ],
    outdir: join(dist, "static"),
    platform: "browser",
    format: "iife",
  }),
]);

cpSync(join(root, "static"), join(dist, "static"), { recursive: true });
// electron-builder.config.cjs puts it into the release's index.
const changes = await build({ ...common, sourcemap: false, entryPoints: [join(root, "src/core/changes.ts")], write: false, platform: "node", format: "esm" });
const { publishedChanges } = await import(`data:text/javascript,${encodeURIComponent(changes.outputFiles[0].text)}`);
writeFileSync(join(dist, "changes.json"), publishedChanges());
// What macOS says as it asks for the microphone, one file a language (electron-builder.config.cjs).
for (const file of readdirSync(join(root, "src/i18n"))) {
  const words = JSON.parse(readFileSync(join(root, "src/i18n", file), "utf8"));
  const lines = { NSMicrophoneUsageDescription: words["mac.microphone"], NSAudioCaptureUsageDescription: words["mac.otherSound"] };
  const dir = join(dist, "mac", `${basename(file, ".json")}.lproj`);
  mkdirSync(dir, { recursive: true });
  const name = (process.env.QUVI_PRODUCT_NAME ?? "").trim() || "quring";
  writeFileSync(join(dir, "InfoPlist.strings"), Object.entries(lines).filter(([, v]) => v).map(([k, v]) => `${k} = ${JSON.stringify(v.replace("{product}", name))};\n`).join(""));
}
cpSync(icon ?? join(root, "assets", "icon.png"), join(dist, "icon.png"));
// xterm.js's stylesheet beside the work space page that bundles its script (src/renderer/workspace.ts): the version the
// lock pins, from node_modules — nothing is fetched at run time (an air-gapped PC has no CDN).
cpSync(join(root, "node_modules/@xterm/xterm/css/xterm.css"), join(dist, "static", "xterm.css"));
// Share quring-web design tokens (SSOT) and bundled air-gapped fonts with desktop local pages.
const webFrontend = join(root, "..", "quvi-web", "frontend", "src");
const tokensSrc = join(webFrontend, "styles", "tokens.css");
const fontSrcs = [
  ["pretendard", "PretendardVariable.woff2"],
  ["jetbrains-mono", "JetBrainsMono-Regular.woff2"],
  ["jetbrains-mono", "JetBrainsMono-Bold.woff2"],
].map(([dir, file]) => join(webFrontend, "vendor", "shared-css", "vendor", dir, file));
// The voice's small window is drawn by the console's own code (src/renderer/voice.ts), with the console's own style.
const smallWindowSrcs = [join(webFrontend, "voice", "small-window.css"), join(webFrontend, "components", "loading.css")];
// The sign-in screen's logo, one a theme: the pictures quring-web shows where a deployment has set none.
const logoSrcs = [["quvi_logo_blue.png", "logo-light.png"], ["quvi_logo_white.png", "logo-dark.png"]].map(([from, to]) => [join(webFrontend, "vendor", "img", from), to]);
// Without them every var() in style.css is empty and the approval window ships unstyled: stop the build instead.
for (const p of [tokensSrc, ...fontSrcs, ...smallWindowSrcs, ...logoSrcs.map(([from]) => from)]) {
  if (!existsSync(p)) throw new Error(`${p} not found: the local pages take their design tokens and fonts from quring-web`);
}
const rawTokens = readFileSync(tokensSrc, "utf8")
  .replaceAll("@vendor/shared-css/vendor/pretendard/", "./fonts/")
  .replaceAll("@vendor/shared-css/vendor/jetbrains-mono/", "./fonts/");
// Mirror :root[data-theme='dark'] under prefers-color-scheme: dark for Electron local windows.
const darkMatch = /:root\[data-theme='dark'\]\s*\{([\s\S]*?)\n\}/.exec(rawTokens);
const withMediaDark = darkMatch
  ? `${rawTokens}\n@media (prefers-color-scheme: dark) {\n  :root:not([data-theme='light']) {${darkMatch[1]}\n  }\n}\n`
  : rawTokens;
writeFileSync(join(dist, "static", "tokens.css"), withMediaDark, "utf8");
mkdirSync(join(dist, "static", "fonts"), { recursive: true });
for (const p of fontSrcs) cpSync(p, join(dist, "static", "fonts", basename(p)));
for (const p of smallWindowSrcs) cpSync(p, join(dist, "static", basename(p)));
for (const [from, to] of logoSrcs) cpSync(from, join(dist, "static", to));
if (ext?.static) {
  // An extension's HTML and CSS sit beside the shell's, and never replace one of them.
  const shellFiles = new Set(readdirSync(join(root, "static")));
  for (const f of readdirSync(inExt(ext.static))) {
    if (shellFiles.has(f)) throw new Error(`${MANIFEST_FILE}: static/${f} is the shell's own`);
  }
  cpSync(inExt(ext.static), join(dist, "static"), { recursive: true, force: false, errorOnExist: true });
}
console.log(`built dist/ for ${server}${ext ? ` with the extension in ${extDir}` : ""}`);
