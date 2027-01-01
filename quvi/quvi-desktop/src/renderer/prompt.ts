import type { PromptInput, PromptOutput } from "../shared/local";
import { byId, el, local } from "./dom";

void local.input().then((raw) => {
  const v = raw as PromptInput;
  // The title was only the window's; inside the main window there is no title bar to carry it.
  byId("heading").textContent = v.title;
  byId("instructions").textContent = v.instructions;
  const form = byId<HTMLFormElement>("form");
  const fields = byId("fields");
  const inputs = v.prompts.map((p, i) => {
    const input = el("input", { type: p.echo ? "text" : "password", id: `p${i}`, autocomplete: "off" });
    fields.append(el("label", { for: `p${i}` }, p.prompt), input);
    return input;
  });
  inputs[0]?.focus();
  form.onsubmit = (e) => {
    e.preventDefault();
    local.submit(inputs.map((i) => i.value) satisfies PromptOutput);
  };
  // Closed without an answer — inside the main window there is no window to close; as a window it closes the same.
  const cancel = () => local.submit(null);
  byId("cancel").onclick = cancel;
  byId("close").onclick = cancel;
});
