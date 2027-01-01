// The sealing window (ADR cymb1p): a write card's [값 넣기] — the person types a value that only the named nodes may open.
// Drawn by the app, never by the console page. The value stays in this page until [넣기] hands it to the main process,
// which encrypts it to the nodes' keys and sends only the ciphertext. Enter decides nothing: the window may come up while
// the person is typing in the conversation.
import type { SealInput, SealOutput } from "../shared/local";
import { sealValueRefusal } from "../core/sealRules";
import { byId, el, local } from "./dom";
import { say } from "../core/i18n";

void local.input().then((raw) => {
  const v = raw as SealInput;
  byId("heading").textContent = say("seal.title", { key: v.key });
  const rows = byId("rows");
  for (const [label, value] of [
    [say("common.target"), v.target],
    [say("seal.nodes"), v.nodes.join(" · ")],
  ] as [string, string][]) {
    rows.append(el("dt", {}, label), el("dd", {}, value));
  }
  const value = byId<HTMLInputElement>("value");
  const check = byId("check");
  const accept = byId<HTMLButtonElement>("accept");
  byId<HTMLInputElement>("show").onchange = (e) => {
    value.type = (e.target as HTMLInputElement).checked ? "text" : "password";
  };
  value.oninput = () => {
    const bad = value.value === "" ? null : sealValueRefusal(value.value);
    accept.disabled = value.value === "" || bad !== null;
    check.textContent = value.value === "" ? "" : (bad ?? say("seal.length", { n: [...value.value].length }));
  };
  value.onkeydown = (e) => {
    if (e.key === "Enter") e.preventDefault();
  };
  accept.onclick = () => {
    if (sealValueRefusal(value.value) !== null) return;
    local.submit({ value: value.value } satisfies SealOutput);
  };
  byId<HTMLButtonElement>("cancel").onclick = () => {
    value.value = "";
    local.submit({ cancel: true } satisfies SealOutput);
  };
});
