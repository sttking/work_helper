// The download panel (static/downloads.html, main/downloads.ts): draws the rows as the main process says them — the open
// list or the folded pill — sends what the person presses, and tells the main process how much room it needs. Text only:
// nothing it is sent is parsed as HTML.
import { isLive, pillSummary, statusLine } from "../core/downloads";
import type { DownloadRow, DownloadsApi, DownloadsState, RowAction } from "../shared/downloads";
import { byId, el } from "./dom";
import { onLanguage } from "./words";
import { say } from "../core/i18n";

declare global {
  interface Window {
    quringDownloads: DownloadsApi;
  }
}

const api = window.quringDownloads;
const wrap = byId("wrap"), card = byId("card"), title = byId("title"), list = byId("list"), none = byId("none"), foot = byId("foot");
const clear = byId<HTMLButtonElement>("clear"), fold = byId<HTMLButtonElement>("fold");
const pill = byId<HTMLButtonElement>("pill"), ring = byId("ring"), arc = byId("arc") as unknown as SVGCircleElement, glyph = byId("glyph");
const pillLabel = byId("pill-label");
const ARC = 94.25;

/** The console's own line icons (24×24, stroked). */
const ICONS = {
  down: ["M12 5v13", "M6 12l6 6 6-6"],
  check: ["M20 6L9 17l-5-5"],
  alert: ["M12 7v6", "M12 17h.01"],
  fold: ["M6 9l6 6 6-6"],
  folder: ["M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"],
  pause: ["M9 6v12", "M15 6v12"],
  resume: ["M8 5l11 7-11 7z"],
  close: ["M18 6L6 18", "M6 6l12 12"],
} as const;

function icon(name: keyof typeof ICONS): SVGSVGElement {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("class", "i");
  svg.setAttribute("aria-hidden", "true");
  for (const d of ICONS[name]) {
    const p = document.createElementNS(ns, "path");
    p.setAttribute("d", d);
    svg.append(p);
  }
  return svg;
}

function ext(name: string): string {
  const dot = name.lastIndexOf(".");
  return dot > 0 ? name.slice(dot + 1, dot + 5).toUpperCase() : "";
}

function button(label: string, action: RowAction, id: number, picture?: keyof typeof ICONS): HTMLButtonElement {
  const b = picture
    ? el("button", { type: "button", class: "b icon", title: label, "aria-label": label }, icon(picture))
    : el("button", { type: "button", class: "b main" }, label);
  b.addEventListener("click", () => api.act(id, action));
  return b;
}

function row(r: DownloadRow): HTMLElement {
  const ok = r.state === "done" && !r.missing, bad = r.state === "failed";
  const line = statusLine(r);
  const status = el("div", { class: "s" + (ok ? " ok" : bad ? " bad" : "") }, ...(ok ? [icon("check")] : []), el("span", { title: line }, line));
  const text = el("div", {}, el("div", { class: "n" + (r.missing ? " gone" : ""), title: r.name }, r.name), status);
  const acts: HTMLElement[] = [];
  if (r.state === "running") acts.push(button(say("download.pause"), "pause", r.id, "pause"));
  if (r.state === "paused") acts.push(button(say("download.resume"), "resume", r.id, "resume"));
  if (isLive(r.state)) acts.push(button(say("common.cancel"), "cancel", r.id, "close"));
  else if (ok) acts.push(button(say("common.open"), "open", r.id), button(say("download.show"), "show", r.id, "folder"));
  else {
    if (r.retryable) acts.push(button(r.state === "cancelled" ? say("download.again") : say("download.retry"), "retry", r.id));
    acts.push(button(say("common.removeFromList"), "remove", r.id, "close"));
  }
  const out = el("div", { class: "row" + (r.leaving ? " leaving" : "") }, el("div", { class: "fi" }, ext(r.name)), text, el("div", { class: "acts" }, ...acts));
  if (isLive(r.state)) {
    const fill = el("i");
    if (r.state !== "preparing" && r.total > 0) fill.style.width = `${Math.min(100, (r.received / r.total) * 100)}%`;
    out.append(el("div", { class: "bar" + (r.state === "paused" ? " paused" : r.state === "preparing" || r.total <= 0 ? " ind" : "") }, fill));
  }
  return out;
}

/** What the rows come to, in words: the card's head and the pill say the same. */
function summary(rows: DownloadRow[]): string {
  const p = pillSummary(rows);
  if (p.kind === "failed") return say("download.failedCount", { failed: p.failed });
  if (p.kind === "done") return rows.some((r) => r.state === "done") ? say("download.complete") : say("download.wasCanceled");
  if (rows.every((r) => !isLive(r.state) || r.state === "preparing")) return say("download.gettingReady");
  if (rows.every((r) => !isLive(r.state) || r.state === "paused")) return say("download.pausedCount", { live: p.live });
  return p.fraction === null ? say("download.liveCount", { live: p.live }) : say("download.livePercent", { live: p.live, percent: Math.floor(p.fraction * 100) });
}

function drawPill(rows: DownloadRow[]): void {
  const p = pillSummary(rows);
  const moving = rows.some((r) => isLive(r.state) && r.state !== "paused");
  ring.className = "ring" + (moving && p.fraction === null ? " spin" : p.kind === "done" ? " ok" : p.kind === "failed" ? " bad" : "");
  arc.style.strokeDashoffset = String(p.kind !== "live" ? 0 : p.fraction === null ? (moving ? ARC * 0.7 : ARC) : ARC * (1 - p.fraction));
  glyph.replaceChildren(icon(p.kind === "live" ? "down" : p.kind === "failed" ? "alert" : "check"));
  pillLabel.textContent = summary(rows);
}

let state: DownloadsState | null = null;
function draw(s: DownloadsState): void {
  state = s;
  card.hidden = !s.open;
  pill.hidden = s.open;
  // The last rows go with what is around them.
  wrap.classList.toggle("leaving", s.rows.length > 0 && s.rows.every((r) => r.leaving));
  if (s.open) {
    title.textContent = s.listing ? say("common.downloads") : summary(s.rows);
    const keep = list.scrollTop;
    list.replaceChildren(...s.rows.map(row));
    list.scrollTop = keep;
    list.hidden = s.rows.length === 0;
    none.hidden = s.rows.length > 0;
    foot.hidden = !s.listing;
    // What ended well leaves by itself, so there is something to clear only in the whole list.
    clear.hidden = !s.listing || s.rows.every((r) => isLive(r.state));
  } else drawPill(s.rows);
  report();
}

let sent = { w: -1, h: -1 };
function report(): void {
  const r = wrap.getBoundingClientRect();
  const w = Math.ceil(r.width), h = Math.ceil(r.height);
  if (w === sent.w && h === sent.h) return;
  sent = { w, h };
  api.size(w, h);
}
new ResizeObserver(report).observe(wrap);

fold.append(icon("fold"));
fold.addEventListener("click", () => api.panel("fold"));
clear.addEventListener("click", () => api.panel("clear"));
byId("folder").addEventListener("click", () => api.panel("folder"));
pill.addEventListener("click", () => api.panel("open"));
wrap.addEventListener("mouseenter", () => api.hover(true));
wrap.addEventListener("mouseleave", () => api.hover(false));
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") api.panel("fold");
});

api.onState(draw);
onLanguage(api, () => state && draw(state));
api.onStyle((st) => {
  const root = document.documentElement;
  // The tokens the console does not send follow its light or dark theme (tokens.css).
  root.dataset["theme"] = st.scheme;
  for (const [k, v] of Object.entries(st.tokens)) root.style.setProperty(k, v);
});
