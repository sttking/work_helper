// Which language the app speaks (core/i18n.ts): the one the person set on the server, as its page is written in it. Before a sign-in,
// the one last spoken here; on a first start the deployment's own, then the system's.
import { readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { app, type WebContents } from "electron";
import { firstLanguage, language, setLanguage } from "../core/i18n";
import { productName } from "../core/product";
import { LANGUAGE_CHANNEL } from "../shared/language";

const file = () => path.join(app.getPath("userData"), "language.json");
const staying = new Set<WebContents>();
let kept: string | null = null;
let onChange: () => void = () => undefined;

function change(next: string | null): void {
  if (!setLanguage(next)) return;
  for (const wc of staying) if (!wc.isDestroyed()) wc.send(LANGUAGE_CHANNEL, language());
  onChange();
}

/** Before the first word is said. */
export function startLanguage(): void {
  try {
    kept = firstLanguage([(JSON.parse(readFileSync(file(), "utf8")) as { language?: unknown } | null)?.language]);
  } catch {
    // A first start, or a file that cannot be read: as if none was kept.
  }
  setLanguage(kept ?? firstLanguage(app.getPreferredSystemLanguages()));
}

/** What to say again when the language changes, beside the pages that stay. */
export function onLanguageChange(cb: () => void): void {
  onChange = cb;
}

/** The deployment's own language, which only a person who has not signed in here yet is met in. */
export function deploymentLanguage(raw: unknown): void {
  if (kept === null) change(firstLanguage([raw]));
}

/** The language a signed-in person's page is written in. */
export function pageLanguage(raw: unknown): void {
  const next = firstLanguage([raw]);
  if (next === null) return;
  if (next !== kept) {
    kept = next;
    try {
      writeFileSync(file(), JSON.stringify({ language: next }));
    } catch (e) {
      console.warn("[language] not kept:", e instanceof Error ? e.message : String(e));
    }
  }
  change(next);
}

/** The words of a local page's address (renderer/words.ts). */
export const pageWords = (): { product: string; lang: string } => ({ product: productName(), lang: language() });

/** A local page that stays while the language changes. */
export function keepLanguage(wc: WebContents): void {
  staying.add(wc);
  wc.once("destroyed", () => staying.delete(wc));
  // One that was still loading as it changed.
  wc.on("did-finish-load", () => wc.send(LANGUAGE_CHANNEL, language()));
}
