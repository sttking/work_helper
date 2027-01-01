// 서버's work space page (ADR k5ws2e): the host list, a tab per open server split into panes as Windows Terminal does —
// each pane a terminal (xterm.js) on the tab's one connection — the files pane on that connection, following the focused
// pane, port forwards and the transfer queue. Everything it shows comes from the main process as data and is put on the
// page as text — nothing is parsed as HTML.
import { FitAddon } from "@xterm/addon-fit";
import { Terminal } from "@xterm/xterm";
import { formatSize, formatTime, hostListNotes, hostMatches, joinPath, modeString, octal, parentDir, parseOctalMode, shellQuote, tierLabel } from "../shared/wsFormat";
import type { WorkspaceApi, WsEntry, WsEvent, WsFilesAnswer, WsHost, WsOpenAnswer, WsSessionInfo, WsTransfer } from "../shared/workspace";
import { fileIconUrl } from "@contracts/fileIcons";
import type { WorkspaceStyle } from "@contracts/native";
import { byId, el } from "./dom";
import { say } from "../core/i18n";
import { onLanguage } from "./words";

const ws = (window as unknown as { quringWorkspace: WorkspaceApi }).quringWorkspace;

type TermState = "connecting" | "step-up" | "ready" | "closed";

/** One pane: a terminal on its tab's connection, and the files pane's place for it. */
interface Term {
  sid: number;
  host: string;
  hostInfo: WsHost | undefined;
  info: WsSessionInfo | null;
  state: TermState;
  message: string;
  term: Terminal;
  fit: FitAddon;
  /** The terminal's own element, moved into its pane whenever the layout is drawn again. */
  box: HTMLElement;
  overlay: HTMLElement;
  /** The files pane's place for this terminal. */
  dir: string | null;
  entries: WsEntry[];
  selected: Set<string>;
  follow: boolean;
  fontSize: number;
}

/** A tab's layout: a pane, or two parts side by side (`row`) or one above the other (`col`), `ratio` to the first. */
type Layout = { kind: "pane"; sid: number } | { kind: "split"; dir: "row" | "col"; a: Layout; b: Layout; ratio: number };

interface Tab {
  id: number;
  host: string;
  root: Layout;
  /** The pane the keys go to. */
  focus: number;
}

/** A pane is not split below this many columns or rows on either side — the shell would be unusable. */
const MIN_COLS = 20;
const MIN_ROWS = 5;

const terms = new Map<number, Term>();
const tabs: Tab[] = [];
let current: Tab | null = null;
let tabSeq = 0;
let hosts: WsHost[] = [];
let reachUnread = false;
let transfers: WsTransfer[] = [];
let filesShown = true;

const active = (): Term | undefined => (current ? terms.get(current.focus) : undefined);
const panesOf = (n: Layout): number[] => (n.kind === "pane" ? [n.sid] : [...panesOf(n.a), ...panesOf(n.b)]);
const tabOf = (sid: number): Tab | undefined => tabs.find((t) => panesOf(t.root).includes(sid));
const shown = (): Term[] => (current ? panesOf(current.root).map((s) => terms.get(s)!).filter(Boolean) : []);

// ---- the host list ----

async function loadHosts(): Promise<void> {
  const a = await ws.hosts();
  const list = byId("host-list");
  if (!a || !a.ok) {
    list.replaceChildren(el("p", { class: "empty" }, a && !a.ok ? a.error : say("workspace.listUnread")));
    return;
  }
  hosts = a.hosts;
  reachUnread = a.reachUnread;
  drawHosts();
}

function drawHosts(): void {
  const filter = byId<HTMLInputElement>("host-filter").value;
  const live = new Set([...terms.values()].filter((t) => t.state === "ready").map((t) => t.host));
  const on = current?.host;
  const row = (h: WsHost) => {
    const tag =
      h.kind === "internal"
        ? el("span", { class: h.tier === 1 ? "tag t1" : "tag" }, h.tier === 1 ? "T1" : `T${h.tier ?? "?"}`)
        : el("span", { class: h.auth === "password" ? "tag pw" : "tag key" }, h.auth === "password" ? say("workspace.keptAccount") : say("workspace.customer"));
    const open = tabs.filter((t) => t.host === h.host).length;
    const r = el(
      "div",
      { class: `h${h.host === on ? " on" : ""}${h.unavailable ? " off" : ""}`, title: h.unavailable ?? say("workspace.openHint", { where: h.where }) },
      el("span", { class: `dot${live.has(h.host) ? " live" : ""}` }),
      el("div", { class: "nm" }, el("div", {}, h.host), el("div", {}, h.where)),
      ...(open > 1 ? [el("span", { class: "cnt", title: say("workspace.openTabs", { open }) }, String(open))] : []),
      tag,
    );
    r.onclick = () => (h.unavailable ? undefined : openHost(h.host, false));
    return r;
  };
  const list = hosts.filter((h) => hostMatches(h, filter));
  const internal = list.filter((h) => h.kind === "internal");
  const customer = list.filter((h) => h.kind === "customer");
  byId("host-list").replaceChildren(
    ...hostListNotes(reachUnread, hosts.length, list.length).map((note) => el("p", { class: "empty" }, note)),
    ...(internal.length ? [el("div", { class: "grp" }, say("workspace.internal")), ...internal.map(row)] : []),
    ...(customer.length ? [el("div", { class: "grp" }, say("workspace.customers")), ...customer.map(row)] : []),
  );
}

// ---- tabs and panes ----

/** A new tab on `host` — or, when `forward` (the tray, an approval window), its first tab brought forward. */
async function openHost(host: string, forward: boolean): Promise<void> {
  if (forward) {
    const existing = tabs.find((t) => t.host === host);
    if (existing) return showTab(existing);
  }
  const t = await newTerm(host, 13, (cols, rows) => ws.open(host, cols, rows));
  if (!t) return;
  const tab: Tab = { id: ++tabSeq, host, root: { kind: "pane", sid: t.sid }, focus: t.sid };
  tabs.push(tab);
  showTab(tab);
}

/** A terminal for a pane; `start` asks the main process for its shell. Null (and said) when it refused. */
async function newTerm(host: string, fontSize: number, start: (cols: number, rows: number) => Promise<WsOpenAnswer>, cols = 120, rows = 32): Promise<Term | null> {
  const term = new Terminal({
    cursorBlink: true,
    fontFamily: "Cascadia Mono, Consolas, D2Coding, Menlo, monospace",
    fontSize,
    scrollback: 10000,
    theme: termTheme(),
  });
  const fit = new FitAddon();
  term.loadAddon(fit);
  const box = el("div", { class: "term-host" });
  const overlay = el("div", { class: "overlay" });
  const a = await start(cols, rows);
  if (!a || !a.ok) {
    term.dispose();
    flash(a && !a.ok ? a.error : say("workspace.openFailed"));
    return null;
  }
  const t: Term = { sid: a.sid, host, hostInfo: hosts.find((h) => h.host === host), info: null, state: "connecting", message: "", term, fit, box, overlay, dir: null, entries: [], selected: new Set(), follow: true, fontSize };
  terms.set(t.sid, t);
  wireTerminal(t);
  drawOverlay(t);
  return t;
}

function wireTerminal(t: Term): void {
  t.term.open(t.box);
  t.term.onData((d) => {
    if (t.state !== "ready") return;
    ws.input(t.sid, d);
    if (d.includes("\r")) followSoon(t);
  });
  t.term.onResize(({ cols, rows }) => ws.resize(t.sid, cols, rows));
  t.term.onSelectionChange(() => {
    // Selecting copies, as in the terminals people know (PuTTY, MobaXterm).
    const s = t.term.getSelection();
    if (s) ws.clipboard.write(s);
  });
  t.term.attachCustomKeyEventHandler((e) => {
    if (e.type !== "keydown") return true;
    const mod = e.ctrlKey || e.metaKey;
    if (mod && e.shiftKey && e.code === "KeyC") {
      ws.clipboard.write(t.term.getSelection());
      return false;
    }
    if (mod && e.shiftKey && e.code === "KeyV") {
      void ws.clipboard.read().then((s) => s && t.state === "ready" && t.term.paste(s));
      return false;
    }
    if (mod && (e.key === "=" || e.key === "+" || e.key === "-" || e.key === "0") && !e.shiftKey) {
      t.fontSize = e.key === "0" ? 13 : Math.max(8, Math.min(28, t.fontSize + (e.key === "-" ? -1 : 1)));
      t.term.options.fontSize = t.fontSize;
      refit(t);
      return false;
    }
    return true;
  });
  t.box.addEventListener("contextmenu", (e) => {
    e.preventDefault();
    const s = t.term.getSelection();
    if (s) {
      ws.clipboard.write(s);
      t.term.clearSelection();
    } else {
      void ws.clipboard.read().then((c) => c && t.state === "ready" && t.term.paste(c));
    }
  });
}

function showTab(tab: Tab): void {
  current = tab;
  drawAll();
  const t = active();
  if (t && t.state === "ready" && t.dir === null) void listDir(t, null);
  t?.term.focus();
}

/** The keys go to `sid`'s pane; the files pane and the status bar follow it. */
function focusPane(sid: number): void {
  if (!current || current.focus === sid || !panesOf(current.root).includes(sid)) return;
  current.focus = sid;
  drawAll();
  const t = active();
  if (t && t.state === "ready" && t.dir === null) void listDir(t, null);
  t?.term.focus();
}

/** Splits the focused pane — `row` puts the new one on the right, `col` below, `auto` along the longer side. */
async function split(how: "row" | "col" | "auto"): Promise<void> {
  const tab = current;
  const from = active();
  const pane = from && paneEls.get(from.sid);
  if (!tab || !from || !pane) return;
  const r = pane.getBoundingClientRect();
  const dir = how === "auto" ? (r.width >= r.height ? "row" : "col") : how;
  const cols = dir === "row" ? Math.floor(from.term.cols / 2) : from.term.cols;
  const rows = dir === "col" ? Math.floor(from.term.rows / 2) : from.term.rows;
  if (cols < MIN_COLS || rows < MIN_ROWS) return flash(say("workspace.tooNarrow"));
  const t = await newTerm(from.host, from.fontSize, (c, r) => ws.split(from.sid, c, r), cols, rows);
  if (!t) return;
  if (!tabs.includes(tab) || !panesOf(tab.root).includes(from.sid)) {
    // The tab or the pane closed while the main process answered.
    ws.close(t.sid);
    terms.delete(t.sid);
    t.term.dispose();
    return;
  }
  tab.root = replacePane(tab.root, from.sid, { kind: "split", dir, a: { kind: "pane", sid: from.sid }, b: { kind: "pane", sid: t.sid }, ratio: 0.5 });
  tab.focus = t.sid;
  if (current === tab) {
    drawAll();
    t.term.focus();
  } else drawTabs();
}

function replacePane(n: Layout, sid: number, by: Layout): Layout {
  if (n.kind === "pane") return n.sid === sid ? by : n;
  n.a = replacePane(n.a, sid, by);
  n.b = replacePane(n.b, sid, by);
  return n;
}

/** The layout without `sid`'s pane (its sibling takes the room), and the pane the focus moves to; null when it was the last. */
function withoutPane(n: Layout, sid: number): { root: Layout; next: number } | null {
  if (n.kind === "pane") return null;
  if (n.a.kind === "pane" && n.a.sid === sid) return { root: n.b, next: panesOf(n.b)[0]! };
  if (n.b.kind === "pane" && n.b.sid === sid) return { root: n.a, next: panesOf(n.a).at(-1)! };
  for (const side of ["a", "b"] as const) {
    if (!panesOf(n[side]).includes(sid)) continue;
    const r = withoutPane(n[side], sid)!;
    n[side] = r.root;
    return { root: n, next: r.next };
  }
  return null;
}

/** Closes a pane — its shell; the tab goes with its last pane, and the tab's connection with it. */
function closePane(sid: number): void {
  const tab = tabOf(sid);
  dropTerm(sid);
  if (tab) {
    const r = withoutPane(tab.root, sid);
    if (r) {
      tab.root = r.root;
      if (tab.focus === sid) tab.focus = r.next;
    } else removeTab(tab);
  }
  drawAll();
  active()?.term.focus();
}

function closeTab(tab: Tab): void {
  for (const sid of panesOf(tab.root)) dropTerm(sid);
  removeTab(tab);
  drawAll();
  active()?.term.focus();
}

function dropTerm(sid: number): void {
  const t = terms.get(sid);
  ws.close(sid);
  terms.delete(sid);
  window.clearTimeout(followTimers.get(sid));
  followTimers.delete(sid);
  t?.term.dispose();
}

function removeTab(tab: Tab): void {
  const i = tabs.indexOf(tab);
  if (i < 0) return;
  tabs.splice(i, 1);
  if (current === tab) current = tabs[Math.min(i, tabs.length - 1)] ?? null;
}

/** Alt+arrow: the nearest pane on that side of the focused one, as Windows Terminal moves. */
function moveFocus(key: string): void {
  const from = active();
  const a = from && paneEls.get(from.sid)?.getBoundingClientRect();
  if (!current || !a) return;
  let best: number | null = null;
  let bestD = Infinity;
  for (const sid of panesOf(current.root)) {
    const b = paneEls.get(sid)?.getBoundingClientRect();
    if (!b || sid === current.focus) continue;
    const side =
      key === "ArrowLeft" ? b.right <= a.left + 1 : key === "ArrowRight" ? b.left >= a.right - 1 : key === "ArrowUp" ? b.bottom <= a.top + 1 : b.top >= a.bottom - 1;
    const across = key === "ArrowLeft" || key === "ArrowRight" ? b.top < a.bottom && b.bottom > a.top : b.left < a.right && b.right > a.left;
    if (!side || !across) continue;
    const d = Math.hypot(b.left + b.width / 2 - (a.left + a.width / 2), b.top + b.height / 2 - (a.top + a.height / 2));
    if (d < bestD) {
      bestD = d;
      best = sid;
    }
  }
  if (best !== null) focusPane(best);
}

/** Alt+Shift+arrow: moves the nearest divider on that axis around the focused pane. */
function resizePane(key: string): void {
  if (!current) return;
  const axis = key === "ArrowLeft" || key === "ArrowRight" ? "row" : "col";
  const step = key === "ArrowRight" || key === "ArrowDown" ? 0.05 : -0.05;
  let found: Extract<Layout, { kind: "split" }> | null = null;
  const walk = (n: Layout, up: Extract<Layout, { kind: "split" }>[]): void => {
    if (n.kind === "pane") {
      if (n.sid === current!.focus) found = up.filter((s) => s.dir === axis).at(-1) ?? null;
      return;
    }
    walk(n.a, [...up, n]);
    walk(n.b, [...up, n]);
  };
  walk(current.root, []);
  const s = found as Extract<Layout, { kind: "split" }> | null;
  if (!s) return;
  s.ratio = Math.max(0.1, Math.min(0.9, s.ratio + step));
  drawAll();
}

function cycleTab(by: number): void {
  if (tabs.length === 0) return;
  const i = current ? tabs.indexOf(current) : 0;
  showTab(tabs[(i + by + tabs.length) % tabs.length]!);
}

function toggleFiles(): void {
  filesShown = !filesShown;
  drawAll();
}

function drawAll(): void {
  drawTabs();
  drawPanes();
  drawStatus();
  drawHosts();
  drawFiles();
  byId("btn-files").classList.toggle("on", filesShown);
  byId("files").hidden = !filesShown;
  byId("split-files").hidden = !filesShown;
  const t = active();
  byId<HTMLButtonElement>("btn-fwd").disabled = !t?.info?.forwarding;
  requestAnimationFrame(() => shown().forEach(refit));
}

let dragged: Tab | null = null;
function drawTabs(): void {
  byId("tab-list").replaceChildren(
    ...tabs.map((tab) => {
      const panes = panesOf(tab.root).map((s) => terms.get(s)).filter((t): t is Term => !!t);
      const same = tabs.filter((x) => x.host === tab.host);
      const x = el("button", { type: "button", class: "x", title: say("workspace.closeTabAll") }, "✕");
      x.onclick = (e) => {
        e.stopPropagation();
        closeTab(tab);
      };
      const live = panes.some((t) => t.state === "ready");
      const dead = panes.every((t) => t.state === "closed");
      const dot = el("span", { class: `dot${live ? " live" : dead ? " dead" : ""}` });
      const name = same.length > 1 ? `${tab.host} (${same.indexOf(tab) + 1})` : tab.host;
      const count = panes.length > 1 ? [el("span", { class: "count", title: say("workspace.panes", { n: panes.length }) }, `▦ ${panes.length}`)] : [];
      const focused = terms.get(tab.focus);
      const node = el("div", { class: `tab${tab === current ? " on" : ""}`, title: focused?.info?.route ?? tab.host, draggable: "true" }, dot, name, ...count, x);
      node.onclick = () => showTab(tab);
      node.onauxclick = (e) => (e.button === 1 ? closeTab(tab) : undefined);
      // Dragging a tab moves it along the bar, as in Windows Terminal and the browsers.
      node.ondragstart = (e) => {
        dragged = tab;
        e.dataTransfer?.setData("text/plain", "");
        node.classList.add("dragging");
      };
      node.ondragend = () => {
        dragged = null;
        drawTabs();
      };
      node.ondragover = (e) => {
        if (!dragged || dragged === tab) return;
        e.preventDefault();
        e.stopPropagation();
        const before = e.clientX < node.getBoundingClientRect().left + node.offsetWidth / 2;
        node.classList.toggle("drop-before", before);
        node.classList.toggle("drop-after", !before);
      };
      node.ondragleave = () => node.classList.remove("drop-before", "drop-after");
      node.ondrop = (e) => {
        if (!dragged || dragged === tab) return;
        e.preventDefault();
        e.stopPropagation();
        const before = e.clientX < node.getBoundingClientRect().left + node.offsetWidth / 2;
        tabs.splice(tabs.indexOf(dragged), 1);
        tabs.splice(tabs.indexOf(tab) + (before ? 0 : 1), 0, dragged);
        dragged = null;
        drawTabs();
      };
      return node;
    }),
  );
}

/** The layout last built (tab and shape): drawn again only when it changes, so a focused terminal keeps its focus. */
let layout = "";
const paneEls = new Map<number, HTMLElement>();
const shape = (n: Layout): string => (n.kind === "pane" ? String(n.sid) : `${n.dir}${n.ratio}(${shape(n.a)},${shape(n.b)})`);

function drawPanes(): void {
  const box = byId("panes");
  const tab = current;
  const now = tab ? `${tab.id}:${shape(tab.root)}` : "";
  if (now !== layout) {
    const hadFocus = box.contains(document.activeElement);
    layout = now;
    paneEls.clear();
    box.classList.toggle("single", !tab || tab.root.kind === "pane");
    box.replaceChildren(
      tab
        ? buildLayout(tab.root)
        : el(
            "div",
            { class: "placeholder" },
            tabs.length === 0 ? say("workspace.pickHint") : say("workspace.pickAbove"),
            el("small", {}, say("workspace.splitKeys", { alt: keys.alt })),
          ),
    );
    if (hadFocus) active()?.term.focus();
  }
  if (!tab) return;
  for (const sid of panesOf(tab.root)) {
    const pane = paneEls.get(sid);
    const t = terms.get(sid);
    if (!pane || !t) continue;
    pane.classList.toggle("focus", sid === tab.focus);
    if (t.state !== "ready") {
      if (t.overlay.parentElement !== pane) pane.append(t.overlay);
    } else t.overlay.remove();
  }
}

function buildLayout(n: Layout): HTMLElement {
  if (n.kind === "pane") {
    const pane = el("div", { class: "pane" });
    const t = terms.get(n.sid);
    if (t) pane.append(t.box);
    pane.addEventListener("mousedown", () => focusPane(n.sid));
    paneEls.set(n.sid, pane);
    return pane;
  }
  const a = buildLayout(n.a);
  const b = buildLayout(n.b);
  const size = () => {
    a.style.flex = `${n.ratio} 1 0`;
    b.style.flex = `${1 - n.ratio} 1 0`;
  };
  size();
  const box = el("div", { class: `split ${n.dir}` });
  const divider = el("div", { class: "divider", title: say("workspace.dividerHint") });
  divider.onmousedown = (e) => {
    e.preventDefault();
    divider.classList.add("active");
    const r = box.getBoundingClientRect();
    const move = (m: MouseEvent) => {
      n.ratio = Math.max(0.1, Math.min(0.9, n.dir === "row" ? (m.clientX - r.left) / r.width : (m.clientY - r.top) / r.height));
      size();
      shown().forEach(refit);
    };
    const up = () => {
      divider.classList.remove("active");
      layout = current ? `${current.id}:${shape(current.root)}` : "";
      window.removeEventListener("mousemove", move);
      window.removeEventListener("mouseup", up);
    };
    window.addEventListener("mousemove", move);
    window.addEventListener("mouseup", up);
  };
  divider.ondblclick = () => {
    n.ratio = 0.5;
    drawAll();
  };
  box.append(a, divider, b);
  return box;
}

function drawOverlay(t: Term): void {
  const tier1 = t.hostInfo?.tier === 1;
  const box = el("div", { class: `box${tier1 ? " t1" : ""}` });
  if (t.state === "step-up") {
    box.append(
      el("h3", {}, say("workspace.stepUpHint")),
      el("p", { class: "muted" }, t.hostInfo?.where ?? t.host),
      el("p", {}, say("workspace.stepUpWait")),
    );
  } else if (t.state === "connecting") {
    box.append(el("h3", {}, say("workspace.connecting", { host: t.host })), el("p", { class: "muted" }, t.hostInfo?.where ?? ""));
  } else {
    const again = el("button", { type: "button", class: "primary" }, say("workspace.reconnect"));
    again.onclick = () => void reconnect(t);
    const alone = (tabOf(t.sid)?.root.kind ?? "pane") === "pane";
    const close = el("button", { type: "button" }, alone ? say("workspace.closeTab") : say("workspace.closePane"));
    close.onclick = () => closePane(t.sid);
    box.append(el("h3", {}, say("workspace.closed", { host: t.host })), el("p", {}, t.message || ""), el("div", { class: "row" }, again, close));
  }
  t.overlay.replaceChildren(box);
}

async function reconnect(t: Term): Promise<void> {
  t.state = "connecting";
  t.message = "";
  drawOverlay(t);
  drawAll();
  const a = await ws.reconnect(t.sid, t.term.cols, t.term.rows);
  if (!a || !a.ok) {
    t.state = "closed";
    t.message = a && !a.ok ? a.error : say("workspace.reconnectFailed");
    drawOverlay(t);
    drawAll();
  }
}

function refit(t: Term): void {
  if (!t.box.isConnected) return;
  try {
    t.fit.fit();
  } catch {
    /* not laid out yet */
  }
}

function drawStatus(): void {
  const t = active();
  const bar = byId("status");
  bar.classList.toggle("t1", t?.hostInfo?.tier === 1);
  bar.classList.toggle("dead", !!t && t.state === "closed");
  if (!t || !current) {
    byId("st-route").textContent = tabs.length ? say("workspace.pickTab") : say("workspace.pickLeft");
    byId("st-size").textContent = "";
    return;
  }
  const panes = panesOf(current.root);
  const parts = [t.host, t.info?.route ?? t.hostInfo?.where ?? "", tierLabel(t.hostInfo?.kind === "internal" ? (t.hostInfo.tier ?? 1) : null)];
  if (t.info && t.info.forwarding) parts.push(say("workspace.ownKey"));
  if (panes.length > 1) parts.push(say("workspace.paneOf", { at: panes.indexOf(t.sid) + 1, n: panes.length }));
  byId("st-route").textContent = parts.filter(Boolean).join(" · ");
  byId("st-size").textContent = `UTF-8 · ${t.term.cols}×${t.term.rows}`;
}

// ---- the keys: Windows Terminal's ----

const mac = navigator.platform.startsWith("Mac");
const keys = { alt: mac ? "⌥" : "Alt", mod: mac ? "⌘" : "Ctrl" };

/** The space's own keys — taken before the terminal sees them, as Windows Terminal does; null for any other key. */
function shortcut(e: KeyboardEvent): (() => void) | null {
  const alt = e.altKey && !e.ctrlKey && !e.metaKey;
  const mod = (e.ctrlKey || e.metaKey) && !e.altKey;
  if (alt && e.shiftKey && (e.code === "Equal" || e.code === "NumpadAdd")) return () => void split("row");
  if (alt && e.shiftKey && (e.code === "Minus" || e.code === "NumpadSubtract")) return () => void split("col");
  if (alt && e.shiftKey && e.code === "KeyD") return () => void split("auto");
  if (alt && e.key.startsWith("Arrow")) return e.shiftKey ? () => resizePane(e.key) : () => moveFocus(e.key);
  if (mod && e.shiftKey && e.code === "KeyW") return () => current && closePane(current.focus);
  if (mod && e.shiftKey && e.code === "KeyT") return () => current && void openHost(current.host, false);
  if (mod && e.shiftKey && e.code === "KeyF") return toggleFiles;
  if (e.ctrlKey && !e.altKey && !e.metaKey && e.code === "Tab") return () => cycleTab(e.shiftKey ? -1 : 1);
  if (e.ctrlKey && e.altKey && !e.shiftKey && /^Digit[1-9]$/.test(e.code)) {
    const n = Number(e.code.slice(5));
    return () => {
      const tab = n === 9 ? tabs.at(-1) : tabs[n - 1];
      if (tab) showTab(tab);
    };
  }
  return null;
}

window.addEventListener(
  "keydown",
  (e) => {
    // A text box keeps its keys (⌥+arrow moves by word on a Mac); the terminal's own box is a textarea.
    if (e.target instanceof HTMLInputElement) return;
    const run = shortcut(e);
    if (!run) return;
    e.preventDefault();
    e.stopPropagation();
    run();
  },
  true,
);

function drawHelp(): void {
  const row = (k: string, what: string) => el("tr", {}, el("td", {}, el("kbd", {}, k)), el("td", {}, what));
  byId("help").replaceChildren(
    el("b", {}, say("workspace.shortcuts")),
    el("span", { class: "muted" }, say("workspace.likeTerminal")),
    el("h4", {}, say("workspace.pane")),
    el(
      "table",
      {},
      row(`${keys.alt}+Shift+=`, say("workspace.splitRight")),
      row(`${keys.alt}+Shift+-`, say("workspace.splitDown")),
      row(`${keys.alt}+Shift+D`, say("workspace.splitLong")),
      row(`${keys.alt}+←↑→↓`, say("workspace.movePane")),
      row(`${keys.alt}+Shift+←↑→↓`, say("workspace.resizePane")),
      row(`${keys.mod}+Shift+W`, say("workspace.closeThisPane")),
    ),
    el("h4", {}, say("workspace.tab")),
    el(
      "table",
      {},
      row(say("workspace.pressServer"), say("workspace.openNewTab")),
      row(`${keys.mod}+Shift+T`, say("workspace.sameServerTab")),
      row("Ctrl+Tab · Ctrl+Shift+Tab", say("workspace.nextTab")),
      row(`Ctrl+${keys.alt}+1…9`, say("workspace.nthTab")),
      row(say("workspace.dragMiddle"), say("workspace.reorderTabs")),
    ),
    el("h4", {}, say("workspace.asBefore")),
    el(
      "table",
      {},
      row(`${keys.mod}+Shift+C · V`, say("workspace.copyPaste")),
      row(`${keys.mod}+Shift+F`, say("workspace.toggleFiles")),
      row(`${keys.mod}+= · - · 0`, say("workspace.fontSize")),
    ),
  );
}

// ---- events from the main process ----

ws.onEvent((e: WsEvent) => {
  switch (e.type) {
    case "data":
      terms.get(e.sid)?.term.write(e.data);
      return;
    case "state": {
      const t = terms.get(e.sid);
      if (!t) return;
      t.state = e.state;
      if (e.session) t.info = e.session;
      if (e.message) t.message = e.message;
      if (e.state === "closed" && e.message) t.term.write(`\r\n\x1b[33m[${e.message}]\x1b[0m\r\n`);
      drawOverlay(t);
      if (e.state === "ready") {
        t.follow = !!t.info?.follow;
        if (shown().includes(t)) void listDir(t, null);
      }
      drawAll();
      if (e.state === "ready" && active() === t) t.term.focus();
      return;
    }
    case "transfers":
      transfers = e.list;
      drawQueue();
      return;
    case "changed": {
      const t = terms.get(e.sid);
      if (t && t.dir === e.dir) void listDir(t, t.dir);
      return;
    }
    case "style":
      paint(e.style);
      return;
    case "focus":
      void openHost(e.host, true);
      return;
    case "cwd":
      return;
  }
});

// ---- the console's theme (설정) ----

let scheme: WorkspaceStyle["scheme"] = "light";

/** The console's colour tokens on this page, and every terminal in the matching colours. */
function paint(st: WorkspaceStyle): void {
  scheme = st.scheme;
  const root = document.documentElement;
  root.dataset["scheme"] = st.scheme;
  for (const [k, v] of Object.entries(st.tokens)) root.style.setProperty(k, v);
  for (const t of terms.values()) t.term.options.theme = termTheme();
}

/** VS Code's terminal colours for the scheme, on the console's own surface and text colours. */
function termTheme(): NonNullable<Terminal["options"]["theme"]> {
  const css = getComputedStyle(document.documentElement);
  const tok = (k: string, fallback: string) => {
    const v = css.getPropertyValue(k).trim();
    return /^#[0-9a-f]{3,8}$/i.test(v) ? v : fallback;
  };
  const dark = scheme === "dark";
  const base = {
    background: tok("--fill-surface", dark ? "#1f2a3d" : "#ffffff"),
    foreground: tok("--text-primary", dark ? "#f3f4f6" : "#111827"),
    cursor: tok("--text-primary", dark ? "#f3f4f6" : "#111827"),
    selectionBackground: tok("--fill-brand-weak", dark ? "#1d56a6" : "#dce4fd"),
  };
  return dark
    ? { ...base, black: "#000000", red: "#cd3131", green: "#0dbc79", yellow: "#e5e510", blue: "#2472c8", magenta: "#bc3fbc", cyan: "#11a8cd", white: "#e5e5e5",
        brightBlack: "#666666", brightRed: "#f14c4c", brightGreen: "#23d18b", brightYellow: "#f5f543", brightBlue: "#3b8eea", brightMagenta: "#d670d6", brightCyan: "#29b8db", brightWhite: "#e5e5e5" }
    : { ...base, black: "#000000", red: "#cd3131", green: "#00bc00", yellow: "#949800", blue: "#0451a5", magenta: "#bc05bc", cyan: "#0598bc", white: "#555555",
        brightBlack: "#666666", brightRed: "#cd3131", brightGreen: "#14ce14", brightYellow: "#b5ba00", brightBlue: "#0451a5", brightMagenta: "#bc05bc", brightCyan: "#0598bc", brightWhite: "#a5a5a5" };
}

/** A file's or folder's icon — VS Code's Material Icon Theme, the same as the chat's 파일 tab (contracts/src/fileIcons.ts). */
function icon(name: string, kind: "file" | "dir"): HTMLImageElement {
  return el("img", { class: "fi", src: fileIconUrl(name, kind), alt: "", draggable: "false" });
}

// ---- files ----

async function listDir(t: Term, path: string | null): Promise<void> {
  const a = await ws.files(t.sid, { op: "list", path: path ?? "" });
  if (!a) return;
  if (!a.ok) {
    if (t === active()) flashFiles(a.error);
    return;
  }
  t.dir = a.path ?? t.dir;
  t.entries = a.entries ?? [];
  t.selected.clear();
  if (t === active()) drawFiles();
}

function drawFiles(): void {
  const t = active();
  const ready = !!t && t.state === "ready";
  for (const id of ["f-up", "f-reload", "f-upload", "f-upload-dir", "f-download", "f-mkdir"]) byId<HTMLButtonElement>(id).disabled = !ready;
  const path = byId<HTMLInputElement>("f-path");
  const follow = byId("f-follow");
  follow.hidden = !t?.info?.follow;
  follow.querySelector("input")!.checked = !!t?.follow;
  if (document.activeElement !== path) path.value = t?.dir ?? "";
  const rows = byId("f-rows");
  const empty = byId("f-empty");
  if (!t || !ready) {
    rows.replaceChildren();
    empty.hidden = false;
    empty.textContent = t ? say("workspace.filesWhenConnected") : "";
    byId("f-count").textContent = "";
    return;
  }
  empty.hidden = t.entries.length > 0;
  empty.textContent = say("workspace.emptyFolder");
  byId("f-count").textContent = say("workspace.items", { n: t.entries.length, picked: t.selected.size ? say("workspace.selected", { n: t.selected.size }) : "" });
  const up = el("tr", {}, el("td", {}, icon("..", "dir"), ".."), el("td", { class: "num" }), el("td"), el("td"));
  up.ondblclick = () => void listDir(t, parentDir(t.dir ?? "/"));
  rows.replaceChildren(
    ...(t.dir && t.dir !== "/" ? [up] : []),
    ...t.entries.map((f) => {
      const tr = el(
        "tr",
        { class: t.selected.has(f.name) ? "sel" : "", "data-name": f.name },
        el("td", { title: f.kind === "link" ? say("workspace.link", { name: f.name }) : f.name, class: f.kind === "link" ? "link" : "" }, icon(f.name, f.kind === "dir" ? "dir" : "file"), f.name),
        el("td", { class: "num" }, f.kind === "dir" ? "" : formatSize(f.size)),
        el("td", {}, formatTime(f.mtime)),
        el("td", { class: "perm" }, f.mode === undefined ? "" : modeString(f.mode, f.kind)),
      );
      tr.onclick = (e) => select(t, f.name, e);
      tr.ondblclick = () => (f.kind === "dir" || f.kind === "link" ? void listDir(t, joinPath(t.dir ?? "/", f.name)) : void download(t, [f]));
      tr.oncontextmenu = (e) => {
        e.preventDefault();
        if (!t.selected.has(f.name)) {
          t.selected.clear();
          t.selected.add(f.name);
          drawFiles();
        }
        fileMenu(t, e);
      };
      tr.ondragover = (e) => {
        if (f.kind !== "dir" || !e.dataTransfer?.types.includes("Files")) return;
        e.preventDefault();
        e.stopPropagation();
        tr.classList.add("drop-target");
        showDrop(joinPath(t.dir ?? "/", f.name));
      };
      tr.ondragleave = () => tr.classList.remove("drop-target");
      tr.ondrop = (e) => {
        if (f.kind !== "dir") return;
        e.preventDefault();
        e.stopPropagation();
        tr.classList.remove("drop-target");
        dropFiles(t, e, joinPath(t.dir ?? "/", f.name));
      };
      return tr;
    }),
  );
}

let lastClicked: string | null = null;
function select(t: Term, name: string, e: MouseEvent): void {
  if (e.shiftKey && lastClicked) {
    const names = t.entries.map((x) => x.name);
    const [a, b] = [names.indexOf(lastClicked), names.indexOf(name)].sort((x, y) => x - y);
    if (!(e.ctrlKey || e.metaKey)) t.selected.clear();
    for (let i = a!; i <= b!; i++) t.selected.add(names[i]!);
  } else if (e.ctrlKey || e.metaKey) {
    if (t.selected.has(name)) t.selected.delete(name);
    else t.selected.add(name);
    lastClicked = name;
  } else {
    t.selected.clear();
    t.selected.add(name);
    lastClicked = name;
  }
  drawFiles();
}

const chosen = (t: Term) => t.entries.filter((e) => t.selected.has(e.name));

function fileMenu(t: Term, e: MouseEvent): void {
  const pick = chosen(t);
  const one = pick.length === 1 ? pick[0]! : null;
  const item = (label: string, fn: () => void, cls = "") => {
    const d = el("div", cls ? { class: cls } : {}, label);
    d.onclick = () => {
      hideMenu();
      fn();
    };
    return d;
  };
  const items: (HTMLElement | null)[] = [
    pick.length ? item(say("workspace.downloadItem", { count: pick.length > 1 ? say("workspace.countMark", { n: pick.length }) : "" }), () => void download(t, pick)) : null,
    one && one.kind === "dir" ? item(say("common.open"), () => void listDir(t, joinPath(t.dir ?? "/", one.name))) : null,
    one && one.kind === "dir" && t.state === "ready" ? item(say("workspace.cdHere"), () => typeCd(t, joinPath(t.dir ?? "/", one.name))) : null,
    one ? item(say("workspace.copyPath"), () => ws.clipboard.write(joinPath(t.dir ?? "/", one.name))) : null,
    el("hr"),
    one ? item(say("workspace.rename"), () => void rename(t, one)) : null,
    one ? item(say("workspace.chmod"), () => void chmod(t, one)) : null,
    item(say("workspace.newFolder"), () => void mkdir(t)),
    el("hr"),
    one ? item(say("workspace.deleteItem", { empty: one.kind === "dir" ? say("workspace.emptyMark") : "" }), () => void remove(t, one), "danger") : null,
  ];
  const menu = byId("menu");
  menu.replaceChildren(...items.filter((x): x is HTMLElement => x !== null));
  const host = byId("files").getBoundingClientRect();
  const main = document.querySelector(".ws > .main")!.getBoundingClientRect();
  menu.style.left = `${Math.min(e.clientX, host.right - 200) - main.left}px`;
  menu.style.top = `${e.clientY - main.top}px`;
  menu.hidden = false;
}

function hideMenu(): void {
  byId("menu").hidden = true;
}
document.addEventListener("mousedown", (e) => {
  if (!(e.target as HTMLElement).closest("#menu")) hideMenu();
  if (!(e.target as HTMLElement).closest("#fwd, #btn-fwd")) byId("fwd").hidden = true;
  if (!(e.target as HTMLElement).closest("#help, #btn-help")) byId("help").hidden = true;
});

function typeCd(t: Term, dir: string): void {
  ws.input(t.sid, `cd ${shellQuote(dir)}\r`);
  t.term.focus();
}

async function act(t: Term, req: Parameters<WorkspaceApi["files"]>[1], reload = true): Promise<WsFilesAnswer | null> {
  const a = await ws.files(t.sid, req);
  if (a && !a.ok) flashFiles(a.error);
  else if (reload && a && !a.cancelled) await listDir(t, t.dir);
  return a;
}

async function download(t: Term, items: WsEntry[]): Promise<void> {
  const a = await act(t, { op: "download", items: items.map((i) => ({ path: joinPath(t.dir ?? "/", i.name), dir: i.kind === "dir" })) }, false);
  if (a?.ok && a.queued) flashFiles(say("workspace.downloading", { n: a.queued }));
}

async function rename(t: Term, f: WsEntry): Promise<void> {
  const name = await ask(say("workspace.newName"), f.name);
  if (!name || name === f.name) return;
  await act(t, { op: "rename", from: joinPath(t.dir ?? "/", f.name), to: joinPath(t.dir ?? "/", name) });
}

async function chmod(t: Term, f: WsEntry): Promise<void> {
  const v = await ask(say("workspace.modePrompt", { current: f.mode === undefined ? "?" : `${octal(f.mode)} ${modeString(f.mode, f.kind)}` }), f.mode === undefined ? "" : octal(f.mode));
  if (v === null) return;
  const mode = parseOctalMode(v);
  if (mode === null) return flashFiles(say("workspace.modeBad"));
  await act(t, { op: "chmod", path: joinPath(t.dir ?? "/", f.name), mode });
}

async function mkdir(t: Term): Promise<void> {
  const name = await ask(say("workspace.newFolderName"), "");
  if (!name) return;
  await act(t, { op: "mkdir", path: joinPath(t.dir ?? "/", name) });
}

async function remove(t: Term, f: WsEntry): Promise<void> {
  await act(t, { op: "remove", path: joinPath(t.dir ?? "/", f.name), dir: f.kind === "dir" });
}

/** A one-line question in the page (a native prompt is not available to a sandboxed page). */
function ask(label: string, value: string): Promise<string | null> {
  const form = byId<HTMLFormElement>("ask");
  const input = byId<HTMLInputElement>("ask-input");
  byId("ask-label").textContent = label;
  input.value = value;
  form.hidden = false;
  input.focus();
  input.select();
  return new Promise((resolve) => {
    const done = (v: string | null) => {
      form.hidden = true;
      form.onsubmit = null;
      byId("ask-cancel").onclick = null;
      input.onkeydown = null;
      resolve(v);
    };
    form.onsubmit = (e) => {
      e.preventDefault();
      done(input.value.trim());
    };
    byId("ask-cancel").onclick = () => done(null);
    input.onkeydown = (e) => (e.key === "Escape" ? done(null) : undefined);
  });
}

let flashTimer: number | undefined;
function flashFiles(text: string): void {
  const c = byId("f-count");
  c.textContent = text;
  window.clearTimeout(flashTimer);
  flashTimer = window.setTimeout(drawFiles, 4000);
}
function flash(text: string): void {
  byId("st-route").textContent = text;
}

// ---- drag and drop from this PC ----

function showDrop(dir: string): void {
  const d = byId("f-drop");
  d.textContent = say("workspace.dropHere", { dir });
  d.hidden = false;
}

function dropFiles(t: Term, e: DragEvent, dir: string): void {
  byId("f-drop").hidden = true;
  const files = e.dataTransfer?.files;
  if (!files || files.length === 0) return;
  const paths = ws.pathsOf([...files]);
  void act(t, { op: "upload-paths", dir, paths }, false).then((a) => a?.ok && a.queued && flashFiles(say("workspace.uploading", { n: a.queued })));
}

const list = byId("f-list");
list.addEventListener("dragover", (e) => {
  const t = active();
  if (!t || t.state !== "ready" || !e.dataTransfer?.types.includes("Files")) return;
  e.preventDefault();
  showDrop(t.dir ?? "~");
});
list.addEventListener("dragleave", (e) => {
  if (!list.contains(e.relatedTarget as Node)) byId("f-drop").hidden = true;
});
list.addEventListener("drop", (e) => {
  const t = active();
  e.preventDefault();
  if (t && t.state === "ready") dropFiles(t, e, t.dir ?? "");
  else byId("f-drop").hidden = true;
});
// A file dropped anywhere else must not navigate the page.
window.addEventListener("dragover", (e) => e.preventDefault());
window.addEventListener("drop", (e) => e.preventDefault());

// ---- follow the terminal's directory ----

const followTimers = new Map<number, number>();
function followSoon(t: Term): void {
  if (!t.follow || !t.info?.follow) return;
  window.clearTimeout(followTimers.get(t.sid));
  followTimers.set(
    t.sid,
    window.setTimeout(async () => {
      const p = await ws.cwd(t.sid);
      if (p && p !== t.dir) await listDir(t, p);
    }, 600),
  );
}

// ---- the transfer queue ----

function drawQueue(): void {
  const q = byId("queue");
  if (transfers.length === 0) return q.replaceChildren();
  const running = transfers.filter((x) => x.state === "running" || x.state === "queued").length;
  const clear = el("button", { type: "button" }, say("workspace.clearDone"));
  clear.onclick = () => transfers.filter((x) => x.state === "done").forEach((x) => ws.transfer(x.id, "forget"));
  q.replaceChildren(
    el("div", { class: "q-head" }, say("workspace.transferring", { n: running }), el("span", { class: "spacer" }), say("workspace.resumeHint"), clear),
    ...[...transfers].reverse().map((x) => {
      const pct = x.size > 0 ? Math.min(100, Math.floor((x.done / x.size) * 100)) : x.state === "done" ? 100 : 0;
      const bar = el("span", { class: "pb" }, el("i", { style: `width:${pct}%` }));
      const word = { queued: say("workspace.waiting"), running: `${pct}%`, done: say("workspace.done"), failed: say("common.failed"), stopped: say("common.stopped") }[x.state];
      const actions: HTMLElement[] = [];
      if (x.state === "running" || x.state === "queued") {
        const b = el("button", { type: "button" }, say("common.stopped"));
        b.onclick = () => ws.transfer(x.id, "stop");
        actions.push(b);
      }
      if ((x.state === "failed" || x.state === "stopped") && x.resumable) {
        const b = el("button", { type: "button" }, say("workspace.resume"));
        b.onclick = () => ws.transfer(x.id, "resume");
        actions.push(b);
      }
      if (x.state !== "running" && x.state !== "queued") {
        const b = el("button", { type: "button", title: say("common.removeFromList") }, "✕");
        b.onclick = () => ws.transfer(x.id, "forget");
        actions.push(b);
      }
      return el(
        "div",
        { class: "q-row", title: `${x.host}:${x.remote}${x.error ? `\n${x.error}` : ""}` },
        el("span", {}, x.dir === "up" ? "▲" : "▼"),
        el("span", { class: "name" }, `${x.name} · ${x.host}`),
        bar,
        el("span", { class: "num" }, `${formatSize(x.done)}/${formatSize(x.size)}`),
        el("span", {}, el("span", { class: `state ${x.state}` }, word), " ", ...actions),
      );
    }),
  );
}

// ---- port forwarding ----

type Forwards = { ok: true; forwards: { id: number; label: string }[] } | { ok: false; error: string };
let forwards: Forwards | null = null;
let forwardCount = 0;
function drawForwardCount(): void {
  byId("btn-fwd").textContent = say("workspace.forwarding", { count: forwardCount ? ` ${forwardCount}` : "" });
}
drawForwardCount();
function drawForwards(a: Forwards): void {
  forwards = a;
  if (!a.ok) {
    byId("fwd-error").textContent = a.error;
    return;
  }
  byId("fwd-error").textContent = "";
  forwardCount = a.forwards.length;
  drawForwardCount();
  byId("fwd-list").replaceChildren(
    ...a.forwards.map((f) => {
      const t = active();
      const b = el("button", { type: "button" }, say("common.close"));
      b.onclick = () => t && void ws.forward(t.sid, { remove: f.id }).then((r) => r && drawForwards(r));
      return el("li", {}, f.label, " ", b);
    }),
  );
}

byId("btn-fwd").onclick = () => {
  const p = byId("fwd");
  const t = active();
  p.hidden = !p.hidden;
  if (!p.hidden && t) void ws.forward(t.sid, { list: true }).then((r) => r && drawForwards(r));
};
byId<HTMLFormElement>("fwd-form").onsubmit = (e) => {
  e.preventDefault();
  const t = active();
  const input = byId<HTMLInputElement>("fwd-spec");
  if (!t) return;
  void ws.forward(t.sid, { add: input.value }).then((r) => {
    if (!r) return;
    drawForwards(r);
    if (r.ok) input.value = "";
  });
};

// ---- the buttons ----

byId("btn-help").onclick = () => {
  const h = byId("help");
  h.hidden = !h.hidden;
};
byId("btn-files").onclick = toggleFiles;
byId("f-up").onclick = () => {
  const t = active();
  if (t?.dir) void listDir(t, parentDir(t.dir));
};
byId("f-reload").onclick = () => {
  const t = active();
  if (t) void listDir(t, t.dir);
};
byId<HTMLInputElement>("f-path").onkeydown = (e) => {
  const t = active();
  if (e.key === "Enter" && t) void listDir(t, (e.target as HTMLInputElement).value.trim() || null);
};
byId("f-follow").querySelector("input")!.onchange = (e) => {
  const t = active();
  if (!t) return;
  t.follow = (e.target as HTMLInputElement).checked;
  if (t.follow) followSoon(t);
};
byId("f-upload").onclick = () => {
  const t = active();
  if (t) void act(t, { op: "upload-pick", dir: t.dir ?? "", folder: false }, false).then((a) => a?.ok && a.queued && flashFiles(say("workspace.uploading", { n: a.queued })));
};
byId("f-upload-dir").onclick = () => {
  const t = active();
  if (t) void act(t, { op: "upload-pick", dir: t.dir ?? "", folder: true }, false).then((a) => a?.ok && a.queued && flashFiles(say("workspace.uploading", { n: a.queued })));
};
byId("f-download").onclick = () => {
  const t = active();
  if (!t) return;
  const pick = chosen(t);
  if (pick.length === 0) return flashFiles(say("workspace.pickFirst"));
  void download(t, pick);
};
byId("f-mkdir").onclick = () => {
  const t = active();
  if (t) void mkdir(t);
};
byId("f-list").addEventListener("keydown", (e) => {
  const t = active();
  if (!t) return;
  if (e.key === "Delete") {
    const pick = chosen(t);
    if (pick.length === 1) void remove(t, pick[0]!);
  } else if (e.key === "F2") {
    const pick = chosen(t);
    if (pick.length === 1) void rename(t, pick[0]!);
  } else if (e.key === "Backspace" && t.dir) {
    void listDir(t, parentDir(t.dir));
  } else if ((e.ctrlKey || e.metaKey) && e.key === "a") {
    e.preventDefault();
    t.entries.forEach((x) => t.selected.add(x.name));
    drawFiles();
  }
});
byId<HTMLInputElement>("host-filter").oninput = drawHosts;
byId<HTMLInputElement>("host-filter").onkeydown = (e) => {
  if (e.key !== "Enter") return;
  const first = hosts.find((h) => !h.unavailable && hostMatches(h, (e.target as HTMLInputElement).value));
  if (first) void openHost(first.host, false);
};

// The files pane's width follows the handle.
const handle = byId("split-files");
handle.onmousedown = (e) => {
  e.preventDefault();
  const files = byId("files");
  const start = e.clientX;
  const width = files.getBoundingClientRect().width;
  const move = (m: MouseEvent) => {
    files.style.width = `${Math.max(260, Math.min(window.innerWidth - 500, width - (m.clientX - start)))}px`;
    shown().forEach(refit);
  };
  const up = () => {
    window.removeEventListener("mousemove", move);
    window.removeEventListener("mouseup", up);
  };
  window.addEventListener("mousemove", move);
  window.addEventListener("mouseup", up);
};

window.addEventListener("resize", () => {
  shown().forEach(refit);
  drawStatus();
});

drawHelp();
drawAll();
void loadHosts();
onLanguage(ws, () => {
  drawHelp();
  drawAll();
  drawFiles();
  drawQueue();
  drawForwardCount();
  if (forwards) drawForwards(forwards);
  // Why a server cannot be opened is said by the main process.
  void loadHosts();
});
