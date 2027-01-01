// The window of what conversations may do on this PC and which folders are closed to them (main/pcFiles/pcFilesUse.ts).
// The main process keeps the lists; a press is a request to it, and what it answers is drawn anew, as text.
import type { PcFilesState } from "../shared/local";
import type { Thing } from "../core/pcUse";
import { ASK_WAYS } from "../core/pcShell";
import { askWords, wordsOf } from "../core/pcUseWords";
import { visible } from "../core/visible";
import { byId, el, local } from "./dom";
import { dateTime, say } from "../core/i18n";

const HELD: Record<"system" | "app", string> = {
  get system() { return say("pcFiles.osHolds"); },
  get app() { return say("pcFiles.appHolds"); },
};

/** How far a block holds against it (PCU-I7): said where it is allowed, not only in what is folded. */
const KEEPS: Partial<Record<Thing, () => string>> = {
  shell: () => say("use.shellKeeps"),
  screen: () => say("use.screenKeeps"),
};

let busy = false;

const said = (text: string, note?: string): HTMLElement => el("span", { class: "place-name" }, text, ...(note ? [el("span", { class: "source" }, note)] : []));

function row(text: string, press: string, act: () => void, note?: string): HTMLElement {
  const b = el("button", { type: "button", "aria-label": `${text} ${press}` }, press);
  b.onclick = act;
  return el("li", { class: "place" }, said(text, note), b);
}

/** What allowing it beforehand does, with its two buttons, in the place of what was pressed. */
function drawAsking(s: PcFilesState): void {
  const box = byId("asking");
  box.hidden = s.asking === null;
  byId("allow").hidden = s.asking !== null;
  if (s.asking === null) return box.replaceChildren();
  const { thing, names } = s.asking;
  const radios = (name: string, all: readonly { value: string; text: string }[], first: string) =>
    all.map(({ value, text }) => {
      const box = el("input", { type: "radio", name, checked: value === first });
      return { value, box, label: el("label", { class: "check" }, box, " ", el("span", {}, text)) };
    });
  const which = radios("which", names.map((n) => ({ value: n, text: visible(n) })), names[0] ?? "");
  const ways = thing === "shell" ? radios("ask", ASK_WAYS.map((w) => ({ value: w, text: askWords(w) })), "risky") : [];
  const picked = (of: typeof which): string | null => of.find(({ box }) => box.checked)?.value ?? null;
  const keeps = s.folders ? KEEPS[thing]?.() : undefined;
  const no = el("button", { type: "button" }, say("common.cancel"));
  const yes = el("button", { type: "button", class: "primary" }, say("use.allow"));
  no.onclick = () => draw({ ...s, asking: null });
  yes.onclick = () => void ask("allow", { thing, name: picked(which), ask: picked(ways) });
  box.replaceChildren(
    el("h3", {}, say("pcFiles.allowAsk", { what: wordsOf(thing).can })),
    el("p", {}, wordsOf(thing).note),
    // What the deployment sets comes with a call only, so its word is said as what may be.
    ...(keeps === undefined ? [] : [el("p", { class: "note" }, `${keeps} ${say("pcFiles.keepsUnless")}`)]),
    // Which camera: one alone is named, more are picked from.
    ...(which.length > 1 ? which.map((w) => w.label) : names.map((n) => el("p", { class: "note" }, visible(n)))),
    ...(ways.length > 0 ? [el("p", { class: "ask-how" }, say("use.askHow")), ...ways.map((w) => w.label)] : []),
    el("p", { class: "note" }, say("pcFiles.allowUntil")),
    el("p", { class: "note" }, say("pcFiles.goesTo")),
    el("div", { class: "buttons" }, el("span", { class: "spacer" }), no, yes),
  );
  no.focus();
  box.scrollIntoView?.({ block: "nearest" });
}

function draw(s: PcFilesState): void {
  const problem = byId("problem");
  problem.textContent = s.problem ?? "";
  problem.hidden = s.problem === null;

  byId("grants").replaceChildren(...s.grants.map((g) => row(visible(g.path), say("pcFiles.revoke"), () => void ask("withdraw", g.id), g.brief)));
  if (s.grants.length === 0) byId("grants").append(el("li", { class: "note" }, say("pcFiles.noneOpen")));
  byId("open-note").hidden = s.grants.length === 0;

  byId("allow-box").hidden = s.allowable.length === 0;
  byId("allow").replaceChildren(
    ...s.allowable.map((thing: Thing) => {
      const b = el("button", { type: "button" }, `${wordsOf(thing).can}…`);
      b.onclick = () => void ask("asking", thing);
      return b;
    }),
  );
  drawAsking(s);

  byId("folders").hidden = byId("always-box").hidden = !s.folders;
  const blocked = byId("blocked");
  blocked.replaceChildren(
    ...s.blocked.map((p) => {
      const li = row(p, say("pcFiles.unblock"), () => {
        // Asked once more in its own row: it is within reach of a grant already made of a folder above.
        const yes = el("button", { type: "button", class: "danger" }, say("pcFiles.unblock"));
        const no = el("button", { type: "button" }, say("pcFiles.keepBlock"));
        yes.onclick = () => void ask("unblock", p);
        no.onclick = () => draw(s);
        li.replaceChildren(said(p, say("pcFiles.unblockNote")), no, yes);
        no.focus();
      });
      return li;
    }),
  );
  if (s.blocked.length === 0) blocked.append(el("li", { class: "note" }, say("pcFiles.nothing")));

  byId("suggested-box").hidden = s.suggested === null;
  byId("suggest").hidden = s.suggested !== null;
  byId("suggested").replaceChildren(...(s.suggested ?? []).map((p) => row(p, say("pcFiles.block"), () => void ask("block", p))));
  if (s.suggested?.length === 0) byId("suggested").append(el("li", { class: "note" }, say("pcFiles.noSuggestion")));

  byId("range-box").hidden = s.grants.length === 0;
  byId("range").replaceChildren(...s.grants.map((g) => el("li", { class: "place" }, said(visible(g.path), g.note))));

  byId("held").textContent = s.held ? HELD[s.held] : say("pcFiles.holdUnknown");

  byId("record-box").hidden = s.record.length === 0;
  byId("record").replaceChildren(...s.record.map((r) => el("li", { class: "place" }, said(r.what, [dateTime(r.at), visible(r.path)].filter(Boolean).join(" · ")))));
}

async function ask(name: string, payload: unknown = null): Promise<void> {
  if (busy) return;
  busy = true;
  document.body.classList.add("busy");
  try {
    draw((await local.request(name, payload)) as PcFilesState);
  } finally {
    busy = false;
    document.body.classList.remove("busy");
  }
}

byId("close").onclick = () => local.submit(null);
byId("choose").onclick = () => void ask("choose");
byId("suggest").onclick = () => void ask("suggest");
void ask("state");
