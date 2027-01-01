// The 원격 서버 picker's page (main/remotePicker.ts): the servers quring lists, each with the account commands log in
// as and its tier, a directory browser of the chosen one, then the alias. Every step is a request to the main process,
// which checks it against quring's answer; what comes back goes on the page as text (dom.ts) — host names, directory names
// and quring's words alike.
import { defaultAlias } from "../core/remotePicker";
import type { PickerAttach, PickerAttachAnswer, PickerHost, PickerListAnswer, PickerStateAnswer } from "../shared/local";
import { byId, el, local } from "./dom";
import { say } from "../core/i18n";

const show = (id: string, on: boolean) => {
  byId(id).hidden = !on;
};

function error(text: string | null): void {
  const e = byId("error");
  e.textContent = text ?? "";
  e.hidden = !text;
}

function step(name: "hosts" | "browse" | "attach"): void {
  show("step-hosts", name === "hosts");
  show("step-browse", name === "browse");
  show("step-attach", name === "attach");
}

let hosts: PickerHost[] = [];
let aliases: string[] = [];
let host: PickerHost | null = null;
let path: string | null = null;
let busy = false;

function drawHosts(): void {
  const list = byId("hosts");
  list.replaceChildren();
  if (hosts.length === 0) list.append(el("li", { class: "note" }, say("picker.none")));
  for (const h of hosts) {
    const facts = [h.kind === "fleet" ? say("picker.internal") : say("picker.customer"), h.account, ...(h.tier ? [h.tier] : [])].join(" · ");
    const b = el("button", { type: "button", class: "picker-item", disabled: !h.usable }, h.host, el("span", { class: "source" }, facts));
    b.onclick = () => void browse(h);
    const li = el("li", {}, b);
    if (!h.usable && h.why) li.append(el("p", { class: "note why" }, h.why));
    list.append(li);
  }
}

function drawListing(l: Extract<PickerListAnswer, { ok: true }>): void {
  path = l.path;
  byId("browse-host").textContent = l.host;
  const nav = byId("crumbs");
  nav.replaceChildren();
  l.crumbs.forEach((c, i) => {
    if (i > 1) nav.append(el("span", { class: "sep" }, "/"));
    const b = el("button", { type: "button", class: "crumb" }, c.name);
    b.onclick = () => void list(c.path);
    nav.append(b);
  });
  const dirs = byId("dirs");
  dirs.replaceChildren();
  if (l.parent !== null) {
    const up = el("button", { type: "button", class: "picker-item" }, "..");
    const parent = l.parent;
    up.onclick = () => void list(parent);
    dirs.append(el("li", {}, up));
  }
  for (const d of l.dirs) {
    const b = el("button", { type: "button", class: "picker-item" }, `${d}/`);
    b.onclick = () => void list(l.path === "/" ? `/${d}` : `${l.path}/${d}`);
    dirs.append(el("li", {}, b));
  }
  if (l.dirs.length === 0) dirs.append(el("li", { class: "note" }, say("picker.noSubdir")));
  show("partial", l.partial);
}

async function request<T>(name: string, payload: unknown): Promise<T | null> {
  if (busy) return null;
  busy = true;
  error(null);
  try {
    return (await local.request(name, payload)) as T;
  } catch (e) {
    error(e instanceof Error ? e.message : String(e));
    return null;
  } finally {
    busy = false;
  }
}

async function browse(h: PickerHost): Promise<void> {
  show("browse-loading", true);
  byId("browse-host").textContent = h.host;
  byId("crumbs").replaceChildren();
  byId("dirs").replaceChildren();
  step("browse");
  const r = await request<PickerListAnswer>("browse", { host: h.host });
  show("browse-loading", false);
  if (!r) return;
  if (!r.ok) {
    error(r.reason);
    step("hosts");
    return;
  }
  host = h;
  drawListing(r);
}

async function list(p: string): Promise<void> {
  show("browse-loading", true);
  const r = await request<PickerListAnswer>("list", { path: p });
  show("browse-loading", false);
  if (!r) return;
  if (!r.ok) return error(r.reason);
  drawListing(r);
}

function toAttach(): void {
  if (!host || path === null) return;
  byId("attach-host").textContent = host.host;
  byId("attach-dir").textContent = path;
  byId("attach-account").textContent = host.account;
  byId("attach-tier").textContent = host.tier ?? "—";
  const alias = byId<HTMLInputElement>("alias");
  if (alias.value.trim() === "") alias.value = defaultAlias(host.host, aliases);
  step("attach");
  alias.focus();
}

async function attach(): Promise<void> {
  if (!host || path === null) return;
  const out: PickerAttach = {
    host: host.host,
    alias: byId<HTMLInputElement>("alias").value.trim(),
    dir: path,
  };
  const r = await request<PickerAttachAnswer>("attach", out);
  if (r && !r.ok) error(r.reason);
  // Added: the main process closes the window.
}

void (async () => {
  byId("back-hosts").onclick = () => {
    error(null);
    step("hosts");
  };
  byId("choose").onclick = () => toAttach();
  byId("back-browse").onclick = () => {
    error(null);
    step("browse");
  };
  // Closed without an answer — inside the main window there is no window to close; as a window it closes the same.
  const cancel = () => local.submit(null);
  byId("cancel").onclick = cancel;
  byId("close").onclick = cancel;
  byId("attach").onclick = () => void attach();
  step("hosts");
  const r = await request<PickerStateAnswer>("state", null);
  show("hosts-loading", false);
  if (!r) return;
  if (!r.ok) return error(r.reason);
  hosts = r.hosts;
  aliases = r.aliases;
  show("unlinked", r.linked === false);
  drawHosts();
})();
