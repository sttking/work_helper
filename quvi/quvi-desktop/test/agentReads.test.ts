// property: of the app's windows on which names of this PC stand the agent reads the same words whatever those files are, how many, how big
// and why they are marked. So neither a name nor what lets one be guessed can go, and the rest of the window still does.
// Rule: PCF-I20, PCU-I7
import { readFileSync } from "node:fs";
import path from "node:path";
import { build } from "esbuild";
import { JSDOM } from "jsdom";
import { beforeAll, expect, it } from "vitest";
import { shownOf } from "../src/core/askWindow";

const root = path.join(__dirname, "..");
const PAGES = ["pc-grant", "pc-look", "pc-files", "approval"];
let scripts: Map<string, string>;
beforeAll(async () => {
  const { outputFiles } = await build({ entryPoints: PAGES.map((n) => ({ in: path.join(root, `src/renderer/${n}.ts`), out: n })), bundle: true, write: false, outdir: "/out",
    platform: "browser", target: "es2023", format: "iife", tsconfig: path.join(root, "tsconfig.json") });
  scripts = new Map(outputFiles.map((f) => [path.basename(f.path, ".js"), f.text]));
}, 60_000);

/** What the page tells, drawn from `input` (or from `state`, which it asks for). */
async function read(page: string, given: object, names: boolean | "never") {
  const { window } = new JSDOM(readFileSync(path.join(root, "static", `${page}.html`), "utf8"), { url: `file:///static/${page}.html?product=Acme&lang=ko`, runScripts: "outside-only", pretendToBeVisual: true });
  let answer: (ask: object) => unknown = () => null;
  Object.assign(window, {
    matchMedia: () => ({ matches: false, addEventListener: () => undefined }),
    ResizeObserver: class { observe() {} disconnect() {} },
    quringLocal: { input: async () => given, request: async () => given, submit() {}, action() {}, height() {}, onShown() {}, onEye: (a: typeof answer) => { answer = a; } },
  });
  // What Chromium has and jsdom has not.
  window.Element.prototype.checkVisibility = function (this: Element) { return !this.closest("[hidden]"); };
  window.eval(scripts.get(page)!);
  await new Promise((r) => setTimeout(r, 20));
  return shownOf(answer({ what: "read", names }))!;
}

const grant = (offers: object[]) => ({ want: "folder", changes: false, conversation: "Lunch", said: "find it", look: "receipts", why: "to add them up", server: "Acme", model: "m", viewers: 0,
  standingAllowed: true, standingDays: 30, scope: "conversation", subfolders: true, offers });
const offer = (p: string, more = {}) => ({ path: p, kind: "folder", why: "name", ...more });
const look = (marked: object[], unreadable: object[]) => ({ conversation: "Lunch", server: "Acme", model: "m", marked, unreadable });
const state = (more: object) => ({ folders: true, allowable: ["screen"], asking: null, grants: [], blocked: [], suggested: null, held: null, record: [], problem: null, ...more });
const approval = (rows: string[][], reasons: object[]) => ({ heading: "Save this file?", rows: [...rows, ["대화", "Lunch"], ["만료", "12:00"]], pcNames: ["파일", "옮길 자리"], accept: "Save", reject: "No", terminal: false, verdict: { reasons } });

it.each<[string, string, object, object, string]>([
  ["the folders that are offered", "pc-grant", grant([offer("D:\\Payroll 2026"), offer("D:\\Payroll old", { third: true }), offer("D:\\pay.xlsx", { kind: "file" })]), grant([]), "receipts"],
  ["the files that are marked", "pc-look", look([{ key: "a", name: "Payroll.xlsx", folder: "D:\\", why: ["3 card numbers"] }, { key: "b", name: "id.pdf", folder: "D:\\", why: ["name"] }], [{ folder: "f", path: "D:\\Scan", names: ["Payroll1.jpg", "x.jpg"] }]),
    look([{ key: "a", name: "b.txt", folder: "C:\\", why: ["name"] }], []), "Lunch"],
  ["what is open and blocked", "pc-files", state({ grants: [{ id: "1", path: "D:\\Payroll", brief: "b", note: "n" }], allowable: [], blocked: ["D:\\Payroll old"], suggested: ["D:\\Payroll x"], held: "app", record: [{ at: 1, path: "D:\\Payroll", what: "read" }] }), state({}), "폴더 막기…"],
  ["a file that is approved", "approval", approval([["파일", "D:\\Payroll.exe"], ["크기", "3 MB"]], [{ part: "Payroll.exe", why: "a file that runs", source: "base" }]), approval([["파일", "C:\\b.txt"]], []), "Save this file?"],
])("tells the agent the same of %s, whatever they are", async (_what, page, one, other, rest) => {
  const told = await read(page, one, "never");
  expect(told).toEqual(await read(page, other, "never"));
  expect(JSON.stringify(told)).toContain(rest);
  expect(JSON.stringify(told)).not.toMatch(/Payroll|onAsking|withheld/);
  // The voice still gets them when the person asks.
  expect(JSON.stringify(await read(page, one, true))).toContain("Payroll");
});

// Rule: PCF-I20
it.each([false, true])("tells neither the voice nor an agent that may read the names (%s) why a file to be saved is marked, and still the other reasons", async (names) => {
  const told = await read("approval", approval([["파일", "D:\\Payroll.xlsx"]], [
    { part: "Payroll.xlsx", why: "a word for sensitive papers", source: "base", untold: true },
    { part: "Payroll.xlsx", why: "more than ten files", source: "base" },
  ]), names);
  expect(JSON.stringify(told)).not.toContain("sensitive papers");
  expect(JSON.stringify(told)).toContain("more than ten files");
  expect(told.withheld).toEqual(["why each file is marked"]);
});

// Rule: PCU-I7
it("says how far a block holds where commands or the screen are allowed beforehand, and only where a folder can be blocked", async () => {
  const lines = async (thing: string, folders = true) => JSON.stringify(await read("pc-files", state({ folders, allowable: [thing], asking: { thing, names: [] } }), true));
  const unless = "회사 설정에 따라 막은 폴더를 막지 않을 수도 있어요.";
  expect(await lines("shell")).toContain(`다 알아보지는 못해요. ${unless}`);
  expect(await lines("screen")).toContain(`화면에 떠 있으면 보일 수 있어요. ${unless}`);
  expect(await lines("mouse")).not.toContain(unless);
  expect(await lines("shell", false)).not.toContain(unless);
});
