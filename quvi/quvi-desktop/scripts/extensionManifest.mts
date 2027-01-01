// What an extension tells the shell's build (scripts/build.mjs) so its bundles ride the same build: the replacements for the
// shell's two empty seams, the scripts of its local pages and of the preloads they or its own views need, the static files
// they load, and the runtime packages the bundle leaves out. Read by Node's own type stripping — erasable syntax only, no imports.
//
// `<dir>/quvi-desktop-extension.json`, every key optional, every path relative to `<dir>`:
//   { "main": "src/main/extensions.ts", "preload": "src/preload/extension.ts",
//     "pages": { "target": "src/renderer/target.ts" }, "preloads": { "workspace": "src/preload/workspace.ts" },
//     "static": "static", "external": ["ssh2"] }

export const MANIFEST_FILE = "quvi-desktop-extension.json";

export interface ExtensionManifest {
  /** Replaces `src/main/extensions.ts`. */
  main?: string;
  /** Replaces `src/preload/extension.ts` (the console bridge's members). */
  preload?: string;
  /** Local pages: name → script, bundled to `dist/static/<name>.js`. The page's `<name>.html` comes from `static`. */
  pages: Record<string, string>;
  /** Extra preloads: name → script, bundled to `dist/preload/<name>.js`. */
  preloads: Record<string, string>;
  /** A directory copied into `dist/static` (the pages' HTML and CSS); it may not overwrite a shell file. */
  static?: string;
  /** Packages the main bundle leaves to `node_modules` at run time. */
  external: string[];
}

export interface Taken {
  /** The shell's own local pages. */
  pages: readonly string[];
  /** The shell's own preloads, and the seam's. */
  preloads: readonly string[];
}

const NAME = /^[a-z][a-z0-9-]{0,40}$/;
const KEYS = ["main", "preload", "pages", "preloads", "static", "external"];

function fail(what: string): never {
  throw new Error(`${MANIFEST_FILE}: ${what}`);
}

function relPath(key: string, v: unknown): string {
  if (typeof v !== "string" || v.length === 0) fail(`${key} must be a path`);
  const parts = v.split(/[\\/]/);
  if (/^([a-zA-Z]:|[\\/])/.test(v) || parts.includes("..")) fail(`${key} must stay inside the extension's directory: ${v}`);
  return v;
}

function named(key: string, v: unknown, taken: readonly string[]): Record<string, string> {
  if (v === undefined) return {};
  if (typeof v !== "object" || v === null || Array.isArray(v)) fail(`${key} must be an object of name → path`);
  const out: Record<string, string> = {};
  for (const [name, path] of Object.entries(v)) {
    if (!NAME.test(name)) fail(`${key}: "${name}" is not a name (lowercase letters, digits and dashes)`);
    if (taken.includes(name)) fail(`${key}: "${name}" is the shell's own`);
    out[name] = relPath(`${key}.${name}`, path);
  }
  return out;
}

export function parseManifest(json: unknown, taken: Taken): ExtensionManifest {
  if (typeof json !== "object" || json === null || Array.isArray(json)) fail("must be an object");
  const m = json as Record<string, unknown>;
  for (const k of Object.keys(m)) if (!KEYS.includes(k)) fail(`unknown key "${k}"`);
  const pages = named("pages", m.pages, taken.pages);
  const preloads = named("preloads", m.preloads, taken.preloads);
  if (m.external !== undefined && (!Array.isArray(m.external) || m.external.some((e) => typeof e !== "string" || e.length === 0))) {
    fail("external must be a list of package names");
  }
  return {
    ...(m.main !== undefined ? { main: relPath("main", m.main) } : {}),
    ...(m.preload !== undefined ? { preload: relPath("preload", m.preload) } : {}),
    pages,
    preloads,
    ...(m.static !== undefined ? { static: relPath("static", m.static) } : {}),
    external: (m.external as string[] | undefined) ?? [],
  };
}
