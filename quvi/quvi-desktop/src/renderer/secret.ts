// The secret slot window (ADR v7sq2k): the agent asks for a value by name, and the person types it here — drawn by the
// app, never by the console page. The agent's description is shown as its words, under a heading that says so. The value
// stays in this page until [넣기] hands it to the main process, which keeps it in memory for the conversation; nothing
// here logs it or shows it unless the person ticks 값 보이기. The window often comes up while the person is typing in the
// conversation, so the keyboard starts nowhere and Enter decides nothing: the value is put in by a press on [넣기].
import type { SecretInput, SecretOutput } from "../shared/local";
import { secretValueRefusal, startsWithOk } from "../core/secrets";
import { byId, el, local } from "./dom";
import { dateTime, say } from "../core/i18n";

void local.input().then((raw) => {
  const v = raw as SecretInput;
  byId("heading").textContent = say("secret.title", { name: v.name });
  const rows = byId("rows");
  const shown: [string, string][] = [
    [say("common.conversation"), v.conversation],
    [say("secret.slot"), `$${v.name}`],
    ...(v.startsWith !== null ? ([[say("secret.format"), say("secret.startsWith", { prefix: v.startsWith })]] as [string, string][]) : []),
    [say("common.expires"), dateTime(v.expiresAt)],
  ];
  for (const [label, value] of shown) rows.append(el("dt", {}, label), el("dd", {}, value));
  byId("about").textContent = v.about;
  byId("replacing").hidden = !v.replacing;

  const value = byId<HTMLInputElement>("value");
  const check = byId("check");
  const accept = byId<HTMLButtonElement>("accept");
  const reject = byId<HTMLButtonElement>("reject");
  const reason = byId<HTMLInputElement>("reason");
  byId<HTMLInputElement>("show").onchange = (e) => {
    value.type = (e.target as HTMLInputElement).checked ? "text" : "password";
  };
  const update = () => {
    const bad = value.value === "" ? null : secretValueRefusal(value.value);
    accept.disabled = value.value === "" || bad !== null;
    if (value.value === "") check.textContent = "";
    else if (bad !== null) check.textContent = bad;
    else {
      const ok = startsWithOk(value.value, v.startsWith);
      const prefix = ok === null ? "" : ok ? say("secret.startsRight", { prefix: v.startsWith }) : say("secret.startsWrong", { prefix: v.startsWith });
      check.textContent = say("secret.length", { n: [...value.value].length, prefix });
    }
  };
  value.oninput = update;
  for (const f of [value, reason]) {
    f.onkeydown = (e) => {
      if (e.key === "Enter") e.preventDefault();
    };
  }
  accept.onclick = () => {
    if (secretValueRefusal(value.value) !== null) return;
    local.submit({ value: value.value } satisfies SecretOutput);
  };
  // [거절…] first opens the field for words to the agent; pressed again it refuses.
  reject.onclick = () => {
    if (reason.hidden) {
      reason.hidden = false;
      byId("reason-label").hidden = false;
      reject.textContent = say("common.reject");
      reason.focus();
      return;
    }
    const why = reason.value.trim();
    value.value = "";
    local.submit({ reject: true, ...(why ? { reason: why } : {}) } satisfies SecretOutput);
  };
});
