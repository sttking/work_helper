// The window that asks to open a place of this PC to a conversation (main/pcFiles/pcGrantAsk.ts). The names in it go nowhere
// else; the answer is which of the shown places the person ticked.
import { visible } from "../core/visible";
import type { PcGrantInput, PcGrantOffer, PcGrantState } from "../shared/local";
import { byId, el, local } from "./dom";
import { say } from "../core/i18n";

const WHY: Record<PcGrantOffer["why"], string> = {
  get name() { return say("grant.nameMatches"); },
  get recent() { return say("grant.recent"); },
  get before() { return say("grant.before"); },
  get chosen() { return say("grant.picked"); },
  get reading() { return say("grant.readOnlyNow"); },
};

const ticked = new Set<string>();
let offers: readonly PcGrantOffer[] = [];
let standingAllowed = false;

function draw(): void {
  byId("offers").replaceChildren(
    ...offers.map((o) => {
      const box = el("input", { type: "checkbox", checked: ticked.has(o.path) });
      box.onchange = () => {
        if (box.checked) ticked.add(o.path);
        else ticked.delete(o.path);
        rest();
      };
      const note = `${o.kind === "folder" ? say("common.folder") : say("common.file")} · ${WHY[o.why]}`;
      return el("li", { class: "place" }, el("label", { class: "check" }, box, el("span", { class: "place-name" }, visible(o.path), el("span", { class: "source" }, note))));
    }),
  );
  byId("none").hidden = offers.length > 0;
  rest();
}

/** What hangs on the ticks. */
function rest(): void {
  const picked = offers.filter((o) => ticked.has(o.path));
  byId<HTMLButtonElement>("yes").disabled = picked.length === 0;
  byId<HTMLInputElement>("subfolders").disabled = picked.length > 0 && picked.every((o) => o.kind === "file");
  byId("third").hidden = !standingAllowed || !picked.some((o) => o.third);
}

void local.input().then((raw) => {
  const i = raw as PcGrantInput;
  byId("heading").textContent = i.changes ? (i.want === "file" ? say("grant.askFileChange") : say("grant.askFolderChange")) : i.want === "file" ? say("grant.askFile") : say("grant.askFolder");
  byId("conversation").textContent = i.conversation || say("pcFiles.untitled");
  byId("said").textContent = i.said ?? "";
  byId("said").hidden = byId("said-label").hidden = i.said === null;
  byId("look").textContent = i.look;
  byId("why").textContent = i.why;
  byId("where").textContent = say("grant.goesTo", { server: i.server, model: i.model });
  if (i.viewers > 0) {
    byId("viewers").textContent = say("grant.viewers", { viewers: i.viewers });
    byId("viewers").hidden = false;
  }
  standingAllowed = i.standingAllowed;
  byId("standing-box").hidden = !standingAllowed;
  byId("standing-label").textContent = i.standingDays === null ? say("grant.keepOpen") : say("grant.keepOpenDays", { days: i.standingDays });
  byId<HTMLInputElement>("subfolders").checked = i.subfolders;
  const standing = byId<HTMLInputElement>("standing-scope");
  standing.checked = standingAllowed && i.scope === "standing";
  byId<HTMLInputElement>("conversation-scope").checked = !standing.checked;

  offers = i.offers;
  if (offers[0]) ticked.add(offers[0].path);
  draw();

  const problem = byId("problem");
  const pick = async (kind: "folder" | "file"): Promise<void> => {
    document.body.classList.add("busy");
    try {
      const s = (await local.request(kind, null)) as PcGrantState;
      offers = s.offers;
      // What the person went and picked is meant instead of what was offered.
      if (s.added.length > 0) for (const o of offers) if (o.why !== "chosen") ticked.delete(o.path);
      for (const p of s.added) ticked.add(p);
      problem.textContent = s.problem ?? "";
      problem.hidden = s.problem === null;
      draw();
    } finally {
      document.body.classList.remove("busy");
    }
  };
  byId("folder").onclick = () => void pick("folder");
  byId("file").onclick = () => void pick("file");
  byId("close").onclick = byId("no").onclick = () => local.submit(null);
  byId("yes").onclick = () =>
    local.submit({
      places: offers.filter((o) => ticked.has(o.path)).map((o) => o.path),
      subfolders: byId<HTMLInputElement>("subfolders").checked,
      scope: standing.checked ? "standing" : "conversation",
    });
  byId("no").focus();
});
