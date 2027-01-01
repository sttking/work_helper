// Every page of the app's own, as it is shipped: its HTML, its script bundled as the build does, and the bridge its own preload gives it.
// None may stop on an error while it starts. The pages share code (renderer/dom.ts) and not a bridge, so a call only some of them
// have ends the others at once — and the page's own tests, which stand a bridge in for it, do not see that.
import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { build } from "esbuild";
import { JSDOM, VirtualConsole } from "jsdom";
import { beforeAll, describe, expect, it } from "vitest";
import { insideQuery, panelQuery } from "../src/core/windowParent";

const root = path.join(__dirname, "..");
const read = (...at: string[]) => readFileSync(path.join(root, ...at), "utf8");
const pages = readdirSync(path.join(root, "static")).filter((f) => f.endsWith(".html")).map((f) => f.slice(0, -".html".length));

/** The preload the main process gives the page: named beside the page's file, and `local` for what localWindow.ts opens by name. */
function preloadOf(page: string): string {
  for (const f of readdirSync(path.join(root, "src/main"), { recursive: true, encoding: "utf8" }).filter((n) => n.endsWith(".ts"))) {
    const code = read("src/main", f);
    const own = code.includes(`"${page}.html"`) && /"preload", "(\w+)\.js"/.exec(code);
    if (own) return own[1]!;
  }
  return "local";
}

async function bundled(dir: "renderer" | "preload", names: readonly string[], more: object): Promise<Map<string, string>> {
  const { outputFiles } = await build({
    entryPoints: names.map((n) => ({ in: path.join(root, `src/${dir}/${n}.ts`), out: n })),
    bundle: true,
    write: false,
    outdir: "/out",
    platform: "browser",
    target: "es2023",
    tsconfig: path.join(root, "tsconfig.json"),
    ...more,
  });
  return new Map(outputFiles.map((f) => [path.basename(f.path, ".js"), f.text]));
}

let scripts: Map<string, string>;
let preloads: Map<string, string>;
beforeAll(async () => {
  [scripts, preloads] = await Promise.all([
    bundled("renderer", pages, { format: "iife" }),
    bundled("preload", [...new Set(pages.map(preloadOf))], { format: "cjs", external: ["electron"] }),
  ]);
}, 60_000);

/** What went wrong while the page started, and the names its preload gave it. */
function start(page: string, query: Record<string, string>): { errors: string[]; bridges: string[] } {
  const errors: string[] = [];
  const said = new VirtualConsole();
  said.on("jsdomError", (e) => errors.push(String((e as Error & { cause?: unknown }).cause ?? e.message)));
  // Its own <script src> is not fetched: the bundle is run in its place, below.
  const { window } = new JSDOM(read("static", `${page}.html`), {
    url: `file:///static/${page}.html?${new URLSearchParams({ product: "Acme", lang: "ko", ...query })}`,
    runScripts: "outside-only",
    pretendToBeVisual: true,
    virtualConsole: said,
  });
  // What Chromium has and jsdom has not.
  Object.assign(window, {
    matchMedia: () => ({ matches: false, addEventListener: () => undefined }),
    ResizeObserver: class { observe() {} disconnect() {} },
    TextEncoder, TextDecoder,
  });
  Object.defineProperty(window.document, "fonts", { value: { addEventListener: () => undefined, load: async () => [], ready: Promise.resolve() } });
  window.HTMLCanvasElement.prototype.getContext = () => null;

  const bridges: string[] = [];
  const electron = {
    contextBridge: { exposeInMainWorld: (name: string, api: unknown) => (bridges.push(name), Object.assign(window, { [name]: api })) },
    // The main process has not answered yet.
    ipcRenderer: { on: () => undefined, send: () => undefined, invoke: () => new Promise(() => undefined) },
    clipboard: {},
    webUtils: {},
  };
  new Function("require", "module", "exports", preloads.get(preloadOf(page))!)(() => electron, { exports: {} }, {});
  try {
    window.eval(scripts.get(page)!);
  } catch (e) {
    errors.push(String(e));
  }
  window.close();
  return { errors, bridges };
}

// Rule: SHL-C23
describe("every page of the app starts with its own bridge", () => {
  it.each(pages.map((page) => [page, preloadOf(page)]))("%s, behind preload/%s", (page, preload) => {
    const { errors, bridges } = start(page, {});
    expect(bridges).toHaveLength(1);
    expect(errors).toEqual([]);
    if (preload !== "local") return;
    // Inside the main window: as a dialog over the console, and as a panel beside it.
    expect(start(page, insideQuery({ width: 460, height: 300 })).errors).toEqual([]);
    expect(start(page, panelQuery(false)).errors).toEqual([]);
  }, 30_000);

  it("only a page that localWindow.ts opens is behind its preload", () => {
    const local = /export type ShellLocalPage\s*=([^;]+);/.exec(read("src/shared/local.ts"))![1]!;
    expect(pages.filter((p) => preloadOf(p) === "local").sort()).toEqual([...local.matchAll(/"([\w-]+)"/g)].map((m) => m[1]).sort());
  });
});
