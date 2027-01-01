import type { MessageInput, MessageOutput } from "../shared/local";
import { byId, el, local } from "./dom";
import { say } from "../core/i18n";

const ICON: Record<MessageInput["kind"], string> = { info: "i", warning: "!", error: "×", question: "?" };

void local.input().then((raw) => {
  const v = raw as MessageInput;
  document.title = v.title;
  const icon = byId("icon");
  icon.classList.add(v.kind);
  icon.textContent = ICON[v.kind];
  byId("title").textContent = v.title;
  byId("heading").textContent = v.message;
  if (v.rows?.length) {
    const rows = byId("rows");
    for (const [label, value] of v.rows) rows.append(el("dt", {}, label), el("dd", { class: "mono" }, value));
    rows.hidden = false;
  }
  if (v.code) {
    byId("code-label").textContent = v.code.label;
    byId("code").textContent = v.code.text;
    byId("code-box").hidden = false;
  }
  if (v.detail) {
    byId("detail").textContent = v.detail;
    byId("detail").hidden = false;
  }
  if (v.error) {
    byId("error").textContent = v.error;
    byId("error-box").hidden = false;
  }
  // The first button is the main one and is drawn rightmost, as in the approval card.
  const labels = v.buttons?.length ? v.buttons : [say("common.ok")];
  const box = byId("buttons");
  const buttons = labels.map((label, i) => {
    const main = i === 0;
    const b = el("button", { type: "button", class: main ? (v.danger ? "primary danger" : "primary") : "" }, label);
    if (labels.length === 2) b.dataset.answers = main ? "approve" : "reject";
    b.onclick = () => local.submit(i satisfies MessageOutput);
    return b;
  });
  for (const b of [...buttons].reverse()) box.append(b);
  buttons[v.defaultId ?? 0]?.focus();
  // Closed without an answer — inside the main window there is no window to close; as a window it closes the same.
  byId("close").onclick = () => local.submit(null);
});
