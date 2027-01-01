// The approval window: what runs, exactly, and — when quring's rules ask it — why (ADR i0qt3s): each reason with the part
// of the command that triggered it, marked again inside the command. Everything from the main process goes on the page as
// text nodes (dom.ts); the marked runs are split here, never parsed. The window often comes up while the person is typing
// in the conversation, so no key carried over may decide it: the focus starts in the reason field (or nowhere when there
// is none), Enter there does nothing, and Tab reaches [거절] then [승인]. There is no "approve all": the window decides
// this one call.
import type { ApprovalInput, ApprovalOutput } from "../shared/local";
import { isSaid } from "../core/i18n";
import { markSegments, sourceLabel } from "../core/verdict";
import { byId, el, local } from "./dom";

/** Say nothing of a file, on the window of any call. */
const isPlain = (label: string): boolean => isSaid("common.conversation", label) || isSaid("common.expires", label);

void local.input().then((raw) => {
  const v = raw as ApprovalInput;
  byId("heading").textContent = v.heading;
  const rows = byId("rows");
  const pcNames = v.rows.filter(([label]) => v.pcNames?.includes(label)).map(([, value]) => value);
  const named = (is: boolean) => ({ "data-names": is && "names of files and folders of this PC" });
  // A size and a reason ("a file that runs") tell of the file whose name is left out.
  const hints = (label: string) => ({ "data-hints": v.pcNames !== undefined && !isPlain(label) });
  for (const [label, value] of v.rows) rows.append(el("dt", {}, label), el("dd", { ...named(v.pcNames?.includes(label) === true), ...hints(label) }, value));
  byId("verdict-box").toggleAttribute("data-hints", v.pcNames !== undefined);
  const reasons = v.verdict?.reasons ?? [];
  if (reasons.length > 0) {
    const list = byId("verdict");
    for (const r of reasons) {
      const li = el("li", {});
      if (r.part !== "") li.append(el("code", { class: "mono part", ...named(pcNames.some((name) => name.includes(r.part))) }, r.part), " ");
      li.append(el("span", { class: "why", "data-untold": r.untold === true && "why each file is marked" }, r.why), el("span", { class: "source" }, sourceLabel(r.source)));
      list.append(li);
    }
    byId("verdict-box").hidden = false;
  }
  if (v.body) {
    byId("body-label").textContent = v.body.label;
    const body = byId("body");
    for (const s of markSegments(v.body.text, reasons.map((r) => r.part))) {
      body.append(s.marked ? el("mark", { class: "trigger" }, s.text) : document.createTextNode(s.text));
    }
    if (v.body.hadHidden) {
      byId("hidden-warning").hidden = false;
    }
  } else {
    byId("body-box").hidden = true;
  }
  if (v.caution) {
    byId("caution").textContent = v.caution;
    byId("caution").hidden = false;
  }
  const remember = byId<HTMLInputElement>("remember");
  byId("remember-box").hidden = v.offerRemember !== true;
  const option = byId<HTMLInputElement>("option");
  byId("option-box").hidden = v.option === undefined;
  byId("option-label").textContent = v.option ?? "";
  const accept = byId<HTMLButtonElement>("accept");
  const reject = byId<HTMLButtonElement>("reject");
  accept.textContent = v.accept;
  reject.textContent = v.reject;
  accept.onclick = () =>
    local.submit({
      approve: true,
      ...(v.offerRemember === true && remember.checked ? { remember: true } : {}),
      ...(v.option !== undefined && option.checked ? { option: true } : {}),
    } satisfies ApprovalOutput);
  reject.onclick = () => {
    const reason = byId<HTMLInputElement>("reason").value.trim();
    local.submit({ approve: false, ...(reason ? { reason } : {}) } satisfies ApprovalOutput);
  };
  const reasonField = byId<HTMLInputElement>("reason");
  reasonField.onkeydown = (e) => {
    if (e.key === "Enter") e.preventDefault();
  };
  if (v.noReason === true) {
    byId("reason-label").hidden = true;
    reasonField.hidden = true;
  }
  if (v.note) byId("note").textContent = v.note;
  const term = byId<HTMLButtonElement>("terminal");
  term.hidden = !v.terminal;
  term.onclick = () => local.action("terminal");
  if (!reasonField.hidden) reasonField.focus();
});
