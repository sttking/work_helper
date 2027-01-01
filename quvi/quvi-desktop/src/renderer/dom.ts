// Small DOM helpers for the local pages. Text only — nothing from the main process is ever parsed as HTML.
import "./words";
import type { LocalApi } from "../shared/local";
import { Settled } from "../core/panel";
import { parseInside } from "../core/windowParent";
import { answer } from "./eye";
import { say } from "../core/i18n";

/** Only the pages behind preload/local.ts have it. The title bar, the downloads, the find bar, the tray's menu and 서버 have their own. */
const api = (window as unknown as { quringLocal?: LocalApi }).quringLocal;
/** Called once the page has filled itself with its input. */
let filled: (() => void) | null = null;
export const local: LocalApi = {
  ...api!,
  input: async () => {
    const v = await api!.input();
    setTimeout(() => filled?.());
    return v;
  },
};

if (api) local.onEye(answer);

/**
 * Drawn inside the main window (main/localWindow.ts): the page's address says so, and the page is laid out as a dimmed
 * backdrop with the dialog card in its middle, at most the size it had as a window (static/style.css `.inside`). Set
 * as the script starts, before the page is first painted.
 */
export const inside: boolean = (() => {
  const card = parseInside(location.search);
  if (!card) return false;
  const root = document.documentElement;
  root.classList.add("inside");
  if (card.width) root.style.setProperty("--card-width", `${card.width}px`);
  if (card.height) root.style.setProperty("--card-height", `${card.height}px`);
  return true;
})();

/**
 * Drawn as a panel (core/panel.ts): the page is the card. It tells the app how high its content is, draws its own head line —
 * whose ask this is and how many more wait — and drops every press that began before the panel had stood still.
 */
export const panel: boolean = (() => {
  const q = new URLSearchParams(location.search);
  if (q.get("panel") !== "1") return false;
  const root = document.documentElement;
  root.classList.add("panel");
  if (q.get("framed") === "1") root.classList.add("framed");

  const card = document.querySelector("main")!;
  const behind = document.createElement("span");
  const head = document.createElement("div");
  head.className = "panel-head";
  const who = document.createElement("span");
  who.textContent = say("frame.askTitle");
  const key = document.createElement("kbd");
  key.textContent = "F6";
  key.title = say("frame.switch");
  behind.className = "panel-behind";
  head.append(who, behind, key);
  card.prepend(head);

  window.addEventListener("focus", () => root.classList.add("keys"));
  window.addEventListener("blur", () => root.classList.remove("keys"));

  const settled = new Settled();
  local.onShown((s) => {
    behind.textContent = s.behind > 0 ? say("frame.behind", { behind: s.behind }) : "";
    if (s.fresh) settled.shown(performance.now());
  });
  let counts = false;
  const begins = (e: Event) => {
    counts = settled.counts(performance.now());
    if (!counts && e.type === "keydown") drop(e);
  };
  const drop = (e: Event) => {
    e.preventDefault();
    e.stopImmediatePropagation();
  };
  window.addEventListener("pointerdown", begins, true);
  window.addEventListener("keydown", begins, true);
  // A button takes the focus as the mouse goes down, and the next Space would press it.
  window.addEventListener("mousedown", (e) => !counts && drop(e), true);
  window.addEventListener("click", (e) => !counts && drop(e), true);

  // Read by layout, not by an observer: nothing is painted, and so nothing observed, while the panel is out of sight.
  const tell = () => local.height(card.scrollHeight + card.offsetHeight - card.clientHeight);
  filled = () => {
    tell();
    // A field given the focus as the page was filled scrolled the card to itself; what is asked is read first.
    card.scrollTop = 0;
    new MutationObserver(tell).observe(card, { subtree: true, childList: true, characterData: true, attributes: true });
    document.fonts.addEventListener("loadingdone", tell);
  };
  return true;
})();

type Attrs = Record<string, string | boolean>;

export function el<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  attrs: Attrs = {},
  ...children: (Node | string)[]
): HTMLElementTagNameMap[K] {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === false) continue;
    e.setAttribute(k, v === true ? "" : v);
  }
  for (const c of children) e.append(typeof c === "string" ? document.createTextNode(c) : c);
  return e;
}

export function byId<T extends HTMLElement = HTMLElement>(id: string): T {
  const e = document.getElementById(id);
  if (!e) throw new Error(`#${id} missing`);
  return e as T;
}
