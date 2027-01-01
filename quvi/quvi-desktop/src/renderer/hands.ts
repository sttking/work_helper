// The bar that tells an agent is using this PC (static/hands.html, main/pcControl/bar.ts). Text only: a conversation's title is
// never parsed as HTML.
import { say } from "../core/i18n";
import type { HandsApi, HandsShown } from "../shared/hands";
import { onLanguage } from "./words";

declare global {
  interface Window {
    quringHands: HandsApi;
  }
}

const api = window.quringHands;
const what = document.querySelector<HTMLElement>("#what")!;
const where = document.querySelector<HTMLElement>("#where")!;
let shown: HandsShown | null = null;

function draw(): void {
  if (!shown) return;
  document.body.dataset["doing"] = shown.doing;
  what.textContent = say(shown.doing === "looks" ? "hands.barLooks" : shown.doing === "acts" ? "hands.barActs" : "hands.barRests");
  where.textContent = shown.conversation;
}

document.querySelector("#stop")!.addEventListener("click", () => api.stop());
api.onShow((s) => {
  shown = s;
  draw();
});
onLanguage(api, draw);
api.onStyle((st) => {
  const root = document.documentElement;
  root.dataset["theme"] = st.scheme;
  for (const [k, v] of Object.entries(st.tokens)) root.style.setProperty(k, v);
});
