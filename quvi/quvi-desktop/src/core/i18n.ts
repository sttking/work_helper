// The app's own words, in the language of the person (src/i18n/<language>.json). The main process decides which one
// (main/language.ts) and hands it to each of the app's pages in its address, as it does the product's name.
//
// A new language is a file beside the others and its line in CATALOGS. A sentence it does not have is shown in English.
import en from "../i18n/en.json";
import ko from "../i18n/ko.json";
import { fillProduct } from "../../../quvi-web/frontend/src/i18n/product";
import { productName } from "./product";

export type Key = keyof typeof en;
type Words = Readonly<Partial<Record<Key, string>>>;
const CATALOGS: Readonly<Record<string, Words>> = { en, ko };
export const LANGUAGES: readonly string[] = Object.keys(CATALOGS);

let now = "en";

export const language = (): string => now;

/** The language the app has words for in what a server, a page or the system says ("ko-KR" is "ko"); null when it has none. */
export function readLanguage(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const name = raw.trim().toLowerCase().split(/[-_]/)[0]!;
  return LANGUAGES.includes(name) ? name : null;
}

/** The first of `said` the app has words for, or null. */
export function firstLanguage(said: readonly unknown[]): string | null {
  for (const raw of said) {
    const l = readLanguage(raw);
    if (l !== null) return l;
  }
  return null;
}

/** True when the language changed; one the app has no words for changes nothing. */
export function setLanguage(raw: unknown): boolean {
  const next = readLanguage(raw);
  if (next === null || next === now) return false;
  now = next;
  return true;
}

const HOLE = /\{(\w+)(?:\|([^|{}]*)\|([^|{}]*))?\}/g;

/**
 * A sentence in the person's language. `{name}` is the value given for it, and `{name|file|files}` the first word when that
 * value is 1 and else the second; `{product}` and its Korean particles are the product's name (core/product.ts). A value goes
 * in as it is: a hole that stands in one is not filled.
 * ⚠ Taken when it runs: a module constant would keep the language the app started in.
 */
export function say(key: Key, values: Readonly<Record<string, unknown>> = {}): string {
  const words = CATALOGS[now]?.[key] ?? en[key];
  return fillProduct(words, productName()).replace(HOLE, (hole, name: string, one?: string, other?: string) => {
    if (!Object.hasOwn(values, name)) return hole;
    return one === undefined ? String(values[name]) : Number(values[name]) === 1 ? one : other!;
  });
}

/** What `work` says, said in `lang`: the words another program sent are told apart from the app's own by it. */
export function inLanguage<T>(lang: string, work: () => T): T {
  const was = now;
  now = lang;
  try {
    return work();
  } finally {
    now = was;
  }
}

/** Whether `text` is the sentence `key` in any language: an extension's window may stand in another than the app's. */
export const isSaid = (key: Key, text: unknown, values?: Readonly<Record<string, unknown>>): boolean =>
  LANGUAGES.some((l) => inLanguage(l, () => say(key, values)) === text);

/** Written the way this PC writes it, unless that is in letters of another language than the app speaks ("오후 3:00"). */
function byPc(write: (locales?: string) => string): string {
  const text = write();
  return /(?!\p{Script=Latin})\p{L}/u.test(text) && readLanguage(Intl.DateTimeFormat().resolvedOptions().locale) !== now ? write(now) : text;
}

/** A day and a time, in the person's words. */
export const dateTime = (at: string | number): string => byPc((l) => new Date(at).toLocaleString(l));
export const day = (at: string | number): string => byPc((l) => new Date(at).toLocaleDateString(l));
