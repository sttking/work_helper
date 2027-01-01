// The words of a local page's own markup (static/*.html): an element names its sentence with `data-t`, an attribute with
// `data-t-title` and the like, and a child stands in the sentence where `{its data-in}` is. Filled as the script starts, before the
// page is first painted. The page's address says the language and the product's name (main/language.ts).
import { type Key, language, say, setLanguage } from "../core/i18n";
import { fillProduct } from "../../../quvi-web/frontend/src/i18n/product";
import { productName, setServerName } from "../core/product";
import type { LanguageApi } from "../shared/language";

const q = new URLSearchParams(location.search);
setServerName(q.get("product"));
setLanguage(q.get("lang"));

const ATTRIBUTES = ["title", "placeholder", "aria-label"];

function fill(): void {
  document.documentElement.lang = language();
  for (const e of document.querySelectorAll<HTMLElement>("[data-t]")) {
    const inside = new Map([...e.children].map((c) => [`{${c.getAttribute("data-in")}}`, c]));
    e.replaceChildren(...say(e.getAttribute("data-t") as Key).split(/(\{\w+\})/).map((part) => inside.get(part) ?? part));
  }
  for (const a of ATTRIBUTES) {
    for (const e of document.querySelectorAll(`[data-t-${a}]`)) e.setAttribute(a, say(e.getAttribute(`data-t-${a}`) as Key));
  }
}
fill();

// An extension's page says the product's name in its own words.
const texts = document.createTreeWalker(document.documentElement, NodeFilter.SHOW_TEXT);
while (texts.nextNode()) {
  const node = texts.currentNode as Text;
  if (node.data.includes("{product")) node.data = fillProduct(node.data, productName());
}

/** For a page that stays: once the person's language changed, its markup says it and `redraw` says the rest. */
export function onLanguage(api: LanguageApi, redraw: () => void): void {
  api.onLanguage((lang) => {
    if (!setLanguage(lang)) return;
    fill();
    redraw();
  });
}
