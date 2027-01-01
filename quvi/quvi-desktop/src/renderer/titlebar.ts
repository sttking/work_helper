// A window's title bar (static/titlebar.html, main/frame.ts): the name, in the console's theme, on a bar that moves the window.
import { hex, inkOn, parseGround } from "../core/frame";
import { updateLabel, updateTip } from "../core/updateButton";
import type { TitleBarApi, TitleBarState } from "../shared/titlebar";
import { byId } from "./dom";
import { onLanguage } from "./words";
import { say } from "../core/i18n";

const api = (window as unknown as { quringTitleBar: TitleBarApi }).quringTitleBar;
const name = byId("name");
const button = byId<HTMLButtonElement>("update");
const label = byId("update-label");
const said = byId("said");
let painted: string[] = [];

function paint(): void {
  const colour = getComputedStyle(document.body).backgroundColor;
  const ground = parseGround(colour);
  if (!ground) return;
  name.style.color = hex(inkOn(ground));
  api.ground(colour);
}

let state: TitleBarState | null = null;
const draw = (s: TitleBarState) => {
  state = s;
  name.textContent = s.asking ? say("titlebar.waiting", { name: s.name }) : s.name;
  document.body.classList.toggle("behind", !s.active);
  const root = document.documentElement;
  for (const k of painted) root.style.removeProperty(k);
  painted = Object.keys(s.style?.tokens ?? {});
  for (const k of painted) root.style.setProperty(k, s.style!.tokens[k]!);
  if (s.style) root.dataset["theme"] = s.style.scheme;
  else delete root.dataset["theme"];
  const u = s.update;
  document.body.classList.toggle("updating", u !== null);
  button.hidden = u === null;
  if (u !== null) {
    label.textContent = updateLabel(u);
    button.title = updateTip(u);
    button.setAttribute("aria-label", updateLabel(u));
    // Not `disabled`: that would drop the keyboard from it.
    button.setAttribute("aria-disabled", String(u.phase !== "ready"));
  }
  // Read out once, when it comes and when it changes.
  const line = u === null ? "" : u.phase === "ready" ? say("titlebar.updateReady") : updateLabel(u);
  if (said.textContent !== line) said.textContent = line;
  paint();
};
api.onState(draw);
onLanguage(api, () => state && draw(state));
button.addEventListener("click", () => button.getAttribute("aria-disabled") !== "true" && api.update());
button.addEventListener("dblclick", (e) => e.stopPropagation());
document.addEventListener("keydown", (e) => {
  if (e.key !== "Escape" && e.key !== "F6" && e.key !== "Tab") return;
  e.preventDefault();
  api.leave();
});
api.onToUpdate(() => button.focus({ focusVisible: true } as FocusOptions));
matchMedia("(prefers-color-scheme: dark)").addEventListener("change", paint);
byId("bar").addEventListener("dblclick", () => api.twice());
paint();
