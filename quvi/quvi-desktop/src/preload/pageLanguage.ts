// The person's language, read off the console's own page: the server writes it on `<html lang>` before the page is drawn.
import { isConsole } from "./theme";

/** Calls `tell` with the language the page is written in, and again when it changes. */
export function watchLanguage(tell: (language: string) => void): void {
  let last = "";
  const look = () => {
    const now = document.documentElement.lang;
    if (now === "" || now === last || !isConsole()) return;
    last = now;
    tell(now);
  };
  document.addEventListener("DOMContentLoaded", () => {
    look();
    new MutationObserver(look).observe(document.documentElement, { attributes: true, attributeFilter: ["lang"] });
  });
  // The style sheet, which tells the console from an error page, may come after the document.
  window.addEventListener("load", look);
}
