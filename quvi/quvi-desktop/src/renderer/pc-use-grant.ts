// The window that asks to use things of this PC (main/pcUse/useAsk.ts). The answer is which of the shown ones, and how long.
import { visible } from "../core/visible";
import type { Thing } from "../core/pcUse";
import type { PcUseGrantInput } from "../shared/local";
import { byId, el, local } from "./dom";
import { type Key, say } from "../core/i18n";
import { askWords, wordsOf } from "../core/pcUseWords";

/** What is said of the places the person blocked: kept out of them, or by the deployment's word not. */
const KEEPS: Partial<Record<Thing, readonly [Key, Key]>> = {
  shell: ["use.shellKeeps", "use.shellKeepsNot"],
  screen: ["use.screenKeeps", "use.screenKeepsNot"],
};

void local.input().then((raw) => {
  const i = raw as PcUseGrantInput;
  byId("ask").textContent = say("use.ask", { things: i.things.map((t) => wordsOf(t.thing).word).join(", ") });
  byId("conversation").textContent = i.conversation || say("pcFiles.untitled");
  byId("said").textContent = i.said ?? "";
  byId("said").hidden = byId("said-label").hidden = i.said === null;
  byId("why").textContent = i.why;
  byId("where").textContent = say("use.goesTo", { server: i.server, model: i.model });
  if (i.viewers > 0) {
    byId("viewers").textContent = say("use.viewers", { viewers: i.viewers });
    byId("viewers").hidden = false;
  }
  const rows = i.things.map((t, n) => {
    const boxes = t.names.map((name) => ({ name, box: el("input", { type: "radio", name: `thing-${n}`, checked: name === t.picked }) }));
    const list = boxes.map(({ name, box }) => el("li", { class: "place" }, el("label", { class: "check" }, box, el("span", { class: "place-name" }, visible(name)))));
    const words = wordsOf(t.thing);
    const keeps = KEEPS[t.thing];
    return {
      parts: [el("h2", {}, words.word), ...(list.length > 0 ? [el("ul", { class: "picker-list" }, ...list)] : []), el("p", { class: "note" }, words.note), ...(keeps === undefined || i.keepsBlocked === null ? [] : [el("p", { class: "note" }, say(i.keepsBlocked ? keeps[0] : keeps[1]))])],
      picked: (): string | null => boxes.find(({ box }) => box.checked)?.name ?? null,
    };
  });
  byId("things").replaceChildren(...rows.flatMap((r) => r.parts));
  byId("standing-box").hidden = !i.standingAllowed;
  byId("standing-label").textContent = i.standingDays === null ? say("use.keep") : say("use.keepDays", { days: i.standingDays });
  const standing = byId<HTMLInputElement>("standing-scope");
  standing.checked = i.standingAllowed && i.scope === "standing";
  byId<HTMLInputElement>("conversation-scope").checked = !standing.checked;

  const ways = (i.asks?.ways ?? []).map((way) => ({ way, box: el("input", { type: "radio", name: "ask", checked: way === i.asks?.first }) }));
  byId("asks").replaceChildren(...ways.map(({ way, box }) => el("label", { class: "check" }, box, " ", el("span", {}, askWords(way)))));
  byId("asks-box").hidden = ways.length === 0;

  byId("close").onclick = byId("no").onclick = () => local.submit(null);
  byId("yes").onclick = () => local.submit({ picked: rows.map((r) => r.picked()), scope: standing.checked ? "standing" : "conversation", ask: ways.find(({ box }) => box.checked)?.way ?? null });
  byId("no").focus();
});
