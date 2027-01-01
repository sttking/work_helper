// Purpose: boundary — the script the shell runs in the server's page, against the way the console saves a file.
import vm from "node:vm";
import { expect, test } from "vitest";
import { Incoming, PIECE_BYTES } from "../src/core/incoming";
import { heldCall, nextPieceCall, type PageMessage, pageScript, phoneCall, readMessage, sessionCall } from "../src/core/pageScript";

const server = "https://quring.example";
const KEY = "run-key";

class Reader {
  result: string | null = null;
  onload: (() => void) | null = null;
  readAsDataURL(b: Blob) {
    void b.arrayBuffer().then((buf) => {
      this.result = `data:${b.type};base64,${Buffer.from(buf).toString("base64")}`;
      this.onload?.();
    });
  }
}

function page(origin = server, status = 200, answer: unknown = {}) {
  const sent: string[] = [];
  const clicked: string[] = [];
  const fetched: { path: string; body: string | undefined }[] = [];
  const again: (() => void)[] = [];
  let n = 0;
  const made = new Map<string, Blob>();
  class Anchor {
    href = "";
    download = "";
    hasAttribute(name: string) { return name === "download" && this.download !== ""; }
    click() { clicked.push(this.href); }
  }
  const root = { dataset: { theme: "dark" }, lang: "en" };
  const window: Record<string, unknown> = { location: { origin }, ReactNativeWebView: { postMessage: (m: string) => sent.push(m) } };
  window.top = window;
  const context = vm.createContext({
    window, Blob, Map, FileReader: Reader, HTMLAnchorElement: Anchor,
    URL: { createObjectURL: (b: Blob) => { const u = `blob:${server}/${++n}`; made.set(u, b); return u; }, revokeObjectURL: (u: string) => made.delete(u) },
    document: { readyState: "complete", documentElement: root, addEventListener() {} },
    MutationObserver: class { observe() {} },
    setInterval: (f: () => void) => { again.push(f); return again.length; }, clearInterval: (id: number) => { if (id > 0) again[id - 1] = () => {}; },
    getComputedStyle: () => ({ getPropertyValue: () => " #1e1e1e" }),
    fetch: (path: string, init?: { body: string }) => {
      fetched.push({ path, body: init?.body });
      return Promise.resolve({ ok: status === 200, status, json: () => Promise.resolve(answer) });
    },
  });
  const run = (js: string) => vm.runInContext(js, context);
  run(`(function () {${pageScript(server, KEY)}})()`);
  const messages = () => sent.map((s) => readMessage(s, KEY)).filter((m): m is PageMessage => m !== null);
  return { run, window, again: () => again.forEach((f) => f()), messages, sent, clicked, fetched, Anchor, url: () => context.URL as { createObjectURL(b: Blob): string; revokeObjectURL(u: string): void } };
}

test("a file saved the console's way arrives whole, though its address is dropped at once", async () => {
  const p = page();
  const bytes = Buffer.alloc(PIECE_BYTES * 2 + 5, 7);
  bytes[PIECE_BYTES] = 200;
  const href = p.url().createObjectURL(new Blob([bytes], { type: "text/csv" }));
  const link = new p.Anchor();
  link.href = href;
  link.download = "표.csv";
  link.click();
  p.url().revokeObjectURL(href);

  const got: Buffer[] = [];
  const incoming = new Incoming(() => ({ write: (d) => { got.push(Buffer.from(d, "base64")); }, discard() {} }));
  let read = 0;
  let last = "";
  for (let i = 0; i < 200 && last !== "done"; i++) {
    await new Promise((r) => setTimeout(r, 5));
    const pieces = p.messages().filter((m) => m.t === "piece");
    for (; read < pieces.length; read++) {
      const m = pieces[read]!;
      expect(m.name).toBe("표.csv");
      last = incoming.take(m);
      if (last === "more") p.run(nextPieceCall(KEY, m.id));
    }
  }
  expect(last).toBe("done");
  expect(Buffer.concat(got).equals(bytes)).toBe(true);
  expect(p.clicked).toEqual([]);
});

test("an empty file is still a file", async () => {
  const p = page();
  const link = new p.Anchor();
  link.href = p.url().createObjectURL(new Blob([]));
  link.download = "empty.txt";
  link.click();
  await new Promise((r) => setTimeout(r, 20));
  expect(p.messages().filter((m) => m.t === "piece")).toMatchObject([{ seq: 0, pieces: 1, data: "" }]);
});

test("any other link is the page's own", () => {
  const p = page();
  const link = new p.Anchor();
  link.href = `${server}/api/files/1`;
  link.download = "a.txt";
  link.click();
  expect(p.clicked).toEqual([`${server}/api/files/1`]);
});

test("the code is traded in the page, and only at the app's word", async () => {
  const p = page();
  p.run(sessionCall("another key", "s", "c", "v"));
  expect(p.fetched).toEqual([]);
  p.run(sessionCall(KEY, "s", "c", "v"));
  expect(p.fetched).toEqual([{ path: "/native/session", body: "{\"code\":\"c\",\"verifier\":\"v\"}" }]);
  await new Promise((r) => setTimeout(r, 5));
  expect(p.messages().at(-1)).toEqual({ t: "session", state: "s", ok: true, status: 200 });
});

test("the phone is registered in the page, and only what the server says of it is told", async () => {
  const phone = { key: "k", name: "Bob's \"phone\"", canShow: false };
  const said = async (status: number) => {
    const p = page(server, status, { ok: true, user: "u-1" });
    p.run(phoneCall("another key", phone));
    expect(p.fetched).toEqual([]);
    p.run(phoneCall(KEY, phone));
    expect(p.fetched.map((f) => [f.path, JSON.parse(f.body!)])).toEqual([["/api/auth/phone", { platform: "android", ...phone }]]);
    await new Promise((r) => setTimeout(r, 5));
    return p.messages().filter((m) => m.t === "phone");
  };
  expect(await said(200)).toEqual([{ t: "phone", took: "yes", user: "u-1" }]);
  expect(await said(404)).toEqual([{ t: "phone", took: "none", user: null }]);
  for (const status of [401, 403, 503]) expect(await said(status)).toEqual([]);
});

test("a page of another origin gets nothing", () => {
  const p = page("https://evil.test");
  expect(p.sent).toEqual([]);
  expect(p.run("window.__quringShell")).toBeUndefined();
});

test("the page's look is told, and a message without this run's key is not heard", () => {
  expect(page().messages()).toContainEqual({ t: "look", dark: true, ground: "#1e1e1e", lang: "en" });
  expect(readMessage(JSON.stringify({ t: "ready", key: "x" }), KEY)).toBeNull();
  expect(readMessage("null", KEY)).toBeNull();
  expect(readMessage(JSON.stringify({ t: "look", key: KEY, dark: false, ground: "url(https://evil.test)" }), KEY)).toEqual({ t: "look", dark: false, ground: null, lang: "" });
});

test("★ a page that has not said what it holds is taken to hold something", () => {
  const p = page();
  p.run(heldCall(KEY, false));
  expect(p.messages().filter((m) => m.t === "held")).toEqual([{ t: "held", held: true }]);
});

test("the page is asked what it holds, and behind another app until it holds nothing", () => {
  const p = page();
  let held = true;
  (p.window.__quringShell as { unsent(ask: () => boolean): void }).unsent(() => held);
  const said = () => p.messages().filter((m) => m.t === "held").map((m) => m.t === "held" && m.held);
  p.run(heldCall("another key", true));
  expect(said()).toEqual([]);
  p.run(heldCall(KEY, true));
  p.again();
  expect(said()).toEqual([true, true]);
  held = false;
  p.again();
  p.again();
  expect(said()).toEqual([true, true, false]);
});

test("an answer that is not a plain no counts as holding", () => {
  const p = page();
  const shell = p.window.__quringShell as { unsent(ask: () => unknown): void };
  shell.unsent(() => { throw new Error("gone"); });
  p.run(heldCall(KEY, false));
  shell.unsent(() => undefined);
  p.run(heldCall(KEY, false));
  expect(p.messages().filter((m) => m.t === "held")).toEqual([{ t: "held", held: true }, { t: "held", held: true }]);
});
