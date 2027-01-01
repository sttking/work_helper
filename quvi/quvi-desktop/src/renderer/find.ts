// The find bar (static/find.html, main/find.ts): the field, how many were found, and the ways to the one before and after.
import { findKey } from "../core/find";
import type { FindApi } from "../shared/find";
import { byId } from "./dom";
import { onLanguage } from "./words";

const api = (window as unknown as { quringFind: FindApi }).quringFind;
const field = byId<HTMLInputElement>("text"), count = byId("count");
const previous = byId<HTMLButtonElement>("previous"), next = byId<HTMLButtonElement>("next");
let painted: string[] = [];

// Also while a syllable is composed, as in Chrome. The field is only read here: writing to it would end the composition.
field.addEventListener("input", () => api.text(field.value));
document.addEventListener("keydown", (e) => {
  const key = findKey(e);
  // Enter on a button is that button's press.
  if (key === null || (key !== "close" && e.target !== field)) return;
  e.preventDefault();
  api.key(key);
});
onLanguage(api, () => undefined);
previous.addEventListener("click", () => api.key("previous"));
next.addEventListener("click", () => api.key("next"));
byId("close").addEventListener("click", () => api.key("close"));

api.onOpen((text) => {
  if (field.value !== text) field.value = text;
  field.focus();
  field.select();
});
api.onFound((found) => {
  count.textContent = found ? `${found.active}/${found.matches}` : "";
  count.classList.toggle("none", found?.matches === 0);
  previous.disabled = next.disabled = !found || found.matches === 0;
});
api.onStyle((style) => {
  const root = document.documentElement;
  for (const k of painted) root.style.removeProperty(k);
  painted = Object.keys(style.tokens);
  for (const k of painted) root.style.setProperty(k, style.tokens[k]!);
  root.dataset["theme"] = style.scheme;
});
