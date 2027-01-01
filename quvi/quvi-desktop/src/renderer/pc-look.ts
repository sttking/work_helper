// The question about files the look marked (main/pcFiles/lookAsk.ts). Leaving them out is the answer the keyboard starts on, and
// that of a window closed; nothing is ticked when the person starts to pick.
import type { PcLookInput, PcLookOutput } from "../shared/local";
import { byId, el, local } from "./dom";
import { say } from "../core/i18n";

void local.input().then((raw) => {
  const { conversation, server, model, marked, unreadable } = raw as PcLookInput;
  const unread = unreadable.reduce((n, g) => n + g.names.length, 0);
  const files = marked.length + unread;
  const one = files === 1;
  const boxes: { box: HTMLInputElement; file?: string; folder?: string }[] = [];

  byId("heading").textContent = one ? say("look.askOne") : say("look.askMany", { n: files });
  // Both, since the second list may be out of sight.
  const counts = [marked.length > 0 && say("look.sensitive", { n: marked.length }), unread > 0 && say("look.unread", { n: unread })].filter((c) => c !== false);
  byId("counts").textContent = say("look.wants", { counts: counts.join(say("look.and")) });
  byId("conversation").textContent = conversation;
  byId("to").textContent = `${server} · ${model}`;

  const row = (what: { file?: string; folder?: string }, name: string, notes: string[], why: string[] = []): HTMLElement => {
    const box = el("input", { type: "checkbox", hidden: true });
    boxes.push({ box, ...what });
    return el("li", {}, el("label", { class: "check" }, box, el("span", { class: "place-name" }, name, ...notes.map((n) => el("span", { class: "source" }, n)), ...why.map((n) => el("span", { class: "source", "data-untold": "why each file is marked" }, n)))));
  };
  byId("marked-box").hidden = marked.length === 0;
  byId("marked").append(...marked.map((f) => row({ file: f.key }, f.name, [f.folder], f.why)));
  byId("unreadable-box").hidden = unreadable.length === 0;
  byId("unreadable").append(
    ...unreadable.map((g) => row({ folder: g.folder }, say("look.pathCount", { path: g.path, n: g.names.length }), [g.names.join(", ")])),
  );

  const answer = (of: (b: HTMLInputElement) => boolean): void => {
    const read = boxes.filter((b) => of(b.box));
    local.submit({ files: read.flatMap((b) => b.file ?? []), folders: read.flatMap((b) => b.folder ?? []) } satisfies PcLookOutput);
  };
  const picking = (on: boolean): void => {
    for (const b of boxes) b.box.hidden = !on;
    for (const id of ["all", "pick", "leave"]) byId(id).hidden = on || (id === "pick" && boxes.length < 2);
    for (const id of ["back", "picked"]) byId(id).hidden = !on;
    count();
    if (on) boxes[0]?.box.focus();
    else byId("leave").focus();
  };
  const count = (): void => {
    const n = boxes.filter((b) => b.box.checked).length;
    byId("picked").textContent = n === 0 ? say("look.withoutAll") : say("look.onlyPicked");
  };
  for (const b of boxes) b.box.onchange = count;

  byId("all").textContent = one ? say("pc.acceptRead") : say("look.allowAll");
  byId("leave").textContent = one ? say("look.readNone") : say("look.without");
  byId("all").onclick = () => answer(() => true);
  byId("leave").onclick = () => answer(() => false);
  byId("close").onclick = () => answer(() => false);
  byId("pick").onclick = () => picking(true);
  byId("back").onclick = () => picking(false);
  byId("picked").onclick = () => answer((b) => b.checked);
  picking(false);
});
