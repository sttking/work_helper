// The tray's menu (static/tray-menu.html, main/trayMenu.ts): rows that do something, and rows that open others under them. Text only:
// a label may be a command of a conversation, and nothing here is parsed as HTML. Every row can be reached with the keyboard, those
// that cannot be chosen too, so that what is running is read out.
import { type Row, step } from "../core/trayMenu";
import type { TrayMenuApi } from "../shared/trayMenu";
import { byId, el } from "./dom";
import { onLanguage } from "./words";

const api = (window as unknown as { quringTrayMenu: TrayMenuApi }).quringTrayMenu;
const card = byId("card"), menu = byId("menu"), icon = byId<HTMLImageElement>("icon"), name = byId("name");
let painted: string[] = [];

/** Pictures by the id a row was given (main/tray.ts); a row without one keeps the room. */
const PICTURES: Record<string, string> = {
  open: "M4 5h16v14H4zM4 9h16",
  downloads: "M12 4v11M7.5 11 12 15.5 16.5 11M5 20h14",
  update: "M20 11a8 8 0 1 0-2.3 6.2M20 5v6h-6",
  terminals: "M5 7l5 5-5 5M12 18h7",
  "changed-keys": "M12 4 21 20H3zM12 10v4M12 17v.01",
  packages: "M4 8l8-4 8 4v8l-8 4-8-4zM4 8l8 4 8-4M12 12v8",
  "pc-folder": "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
  forget: "M5 7h14M10 4h4M7 7l1 13h8l1-13",
  running: "M3 12h4l3-7 4 14 3-7h4",
  recent: "M4 12a8 8 0 1 0 2.6-5.9L4 8.5M4 4v4.5h4.5M12 8v4.5l3 1.5",
  stop: "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM9.5 9.5h5v5h-5z",
  quit: "M12 4v8M7 6.8a7.5 7.5 0 1 0 10 0",
};
const CHEVRON = "M6 9l6 6 6-6";
const CHECK = "M5 12.5l4.5 4.5L19 7.5";

function picture(d: string, className = ""): SVGSVGElement {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  if (className) svg.setAttribute("class", className);
  const p = document.createElementNS("http://www.w3.org/2000/svg", "path");
  p.setAttribute("d", d);
  svg.append(p);
  return svg;
}

function drawRow(r: Row, top: boolean): HTMLElement[] {
  if (r.separator) return [el("div", { class: "line", role: "separator" })];
  const opens = r.rows !== null && r.enabled;
  const row = el("div", {
    class: `row ${r.name}`,
    role: r.checked === null ? "menuitem" : "menuitemcheckbox",
    tabindex: "-1",
    title: r.label,
    "aria-disabled": String(!r.enabled),
  });
  if (r.checked !== null) row.setAttribute("aria-checked", String(r.checked));
  if (opens) row.setAttribute("aria-expanded", "false");
  const d = r.checked ? CHECK : PICTURES[r.name];
  if (d) row.append(picture(d));
  else if (top || r.checked !== null) row.append(el("span", { class: "mark" }));
  row.append(el("span", { class: "words" }, r.label));
  row.addEventListener("pointermove", () => document.activeElement !== row && row.focus({ preventScroll: true, focusVisible: false } as FocusOptions));
  if (!opens) {
    if (r.enabled) row.addEventListener("click", () => api.choose(r.id));
    return [row];
  }
  row.append(picture(CHEVRON, "chevron"));
  const group = el("div", { class: "group", role: "group", "aria-label": r.label }, ...r.rows!.flatMap((x) => drawRow(x, false)));
  group.hidden = true;
  row.addEventListener("click", () => open(row, group.hidden !== false));
  return [row, group];
}

const groupOf = (row: Element): HTMLElement | null => (row.hasAttribute("aria-expanded") ? (row.nextElementSibling as HTMLElement) : null);

/** Opens or closes a row. One is open at a time beside its siblings, so that the menu stays short. */
function open(row: HTMLElement, wanted: boolean): void {
  const set = (r: Element, on: boolean) => {
    r.setAttribute("aria-expanded", String(on));
    groupOf(r)!.hidden = !on;
  };
  if (wanted) for (const other of row.parentElement!.children) if (other !== row && other.getAttribute("aria-expanded") === "true") set(other, false);
  set(row, wanted);
  if (wanted) groupOf(row)!.scrollIntoView({ block: "nearest" });
  row.scrollIntoView({ block: "nearest" });
}

const seen = (): HTMLElement[] => [...menu.querySelectorAll<HTMLElement>(".row")].filter((r) => r.closest(".group[hidden]") === null);
const go = (row: HTMLElement | undefined | null) => row?.focus({ focusVisible: true } as FocusOptions);

document.addEventListener("keydown", (e) => {
  const rows = seen();
  const row = (document.activeElement as HTMLElement | null)?.closest<HTMLElement>(".row") ?? null;
  const at = row ? rows.indexOf(row) : -1;
  const group = row && groupOf(row);
  switch (e.key) {
    case "ArrowDown":
      go(rows[step(at, 1, rows.length)]);
      break;
    case "ArrowUp":
      go(rows[step(at, -1, rows.length)]);
      break;
    case "Home":
      go(rows[0]);
      break;
    case "End":
      go(rows.at(-1));
      break;
    case "ArrowRight":
      if (!row || !group) break;
      if (group.hidden) open(row, true);
      else go(group.querySelector<HTMLElement>(".row"));
      break;
    case "ArrowLeft": {
      if (row && group && !group.hidden) open(row, false);
      else go(row?.closest(".group")?.previousElementSibling as HTMLElement | undefined);
      break;
    }
    case "Enter":
    case " ":
      if (!e.repeat) row?.click();
      break;
    case "Escape":
      api.leave(true);
      break;
    case "Tab":
      break;
    default:
      return;
  }
  e.preventDefault();
});
// The window is larger than the card: a press beside it is one outside the menu.
document.addEventListener("pointerdown", (e) => !card.contains(e.target as Node) && api.leave(false));

api.onShow((s) => {
  card.hidden = s === null;
  menu.replaceChildren();
  if (s === null) return;
  document.body.classList.toggle("up", s.up);
  name.textContent = s.name;
  icon.src = s.icon;
  menu.setAttribute("aria-label", s.name);
  menu.append(...s.rows.flatMap((r) => drawRow(r, true)));
  menu.scrollTop = s.up ? menu.scrollHeight : 0;
  // Reading it lays it out.
  void menu.offsetHeight;
  if (s.byKey) go(seen()[0]);
  else menu.focus({ preventScroll: true });
  api.drawn(s.seq);
});
// Its rows come said with each showing.
onLanguage(api, () => undefined);
api.onStyle((s) => {
  const root = document.documentElement;
  for (const k of painted) root.style.removeProperty(k);
  painted = Object.keys(s.tokens);
  for (const k of painted) root.style.setProperty(k, s.tokens[k]!);
  root.dataset["theme"] = s.scheme;
});
