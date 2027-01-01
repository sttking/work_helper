// The voice's small window (static/voice.html, main/voice.ts): what the voice does and says, and what the person's agents do, while the
// person is in another window. Text only: nothing it is sent is parsed as HTML.
// The console's own drawing, built into the app, so that the two never differ.
import { drawOrb, follow, type OrbState } from "../../../quvi-web/frontend/src/voice/orb";
import { Press } from "../../../quvi-web/frontend/src/voice/press";
import { type SmallShown, smallView } from "../../../quvi-web/frontend/src/voice/smallView";
import type { VoiceApi } from "../shared/voice";
import { onLanguage } from "./words";
import { say } from "../core/i18n";

declare global {
  interface Window {
    quringVoice: VoiceApi;
  }
}

const api = window.quringVoice;
let shown: SmallShown | null = null;
const small = smallView(document, {
  press(what) {
    api.press(what);
    if (what !== "copy" || !shown?.copy) return;
    shown = { ...shown, copy: { label: say("voice.copied"), isDone: true } };
    small.show(shown);
  },
  go: (to) => api.press(to ?? "open"),
  // main/voice.ts gives the window the height of its lines.
  grow: () => {},
});
const { logo } = small;
const press = new Press({ tap: () => api.press("mic"), hold: () => api.press("held"), letGo: () => api.press("up") });
logo.addEventListener("pointerdown", (e) => {
  if (e.button !== 0) return;
  logo.setPointerCapture?.(e.pointerId);
  // The window may have gone under the press before, whose end then never came.
  press.cancel();
  api.press("down");
  press.down();
});
logo.addEventListener("pointerup", () => press.up());
logo.addEventListener("pointercancel", () => press.cancel());
logo.addEventListener("contextmenu", (e) => e.preventDefault());
// A press from the keyboard or an assistive tool has no pointer.
logo.addEventListener("click", (e) => {
  if (e.detail === 0) api.press("mic");
});
const orb = document.createElement("canvas");
orb.setAttribute("aria-hidden", "true");
logo.append(orb);
document.body.append(small.root);

const still = window.matchMedia("(prefers-reduced-motion: reduce)");
const SOUNDS = new Set<OrbState>(["listening", "hearing", "speaking"]);
let doing: OrbState = "muted";
let level = 0;
let last = performance.now();
let height = 0;

function draw(now: number): void {
  const g = orb.getContext("2d");
  if (!g) return;
  const size = Math.round(56 * window.devicePixelRatio);
  if (orb.width !== size) orb.width = orb.height = size;
  height = follow(height, SOUNDS.has(doing) ? level : 0, Math.max(0, now - last));
  last = now;
  const { color, outlineColor } = getComputedStyle(orb);
  // Standing still, the waves are drawn at a middling height, so that the shape tells the state.
  drawOrb(g, size, doing, still.matches ? 0.6 : height, still.matches ? 0 : now / 1000, color, outlineColor);
  requestAnimationFrame(draw);
}
requestAnimationFrame(draw);

api.onState((s) => {
  doing = s.orb;
  orb.className = `orb ${doing}`;
  shown = s.view;
  small.show(shown);
});
// What it shows comes said with each state.
onLanguage(api, () => undefined);
api.onLevel((now) => {
  level = now;
});
api.onStyle((st) => {
  const root = document.documentElement;
  root.dataset["theme"] = st.scheme;
  for (const [k, v] of Object.entries(st.tokens)) root.style.setProperty(k, v);
});
