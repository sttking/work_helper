import { productId, productName } from '../branding';
import en from './en.json';
import ko from './ko.json';
import { fillProduct } from './product';

// A top-level `$`-prefixed key is metadata for `script/check_glossary.py` (`$notTerm`), not a sentence.
export type StringKey = Exclude<keyof typeof en, `$${string}`>;

// The screen languages: a new one is its file and its name here. i18n.test.ts says which lists outside this module go with it.
export const catalogs = { en, ko } satisfies Record<string, Partial<Record<StringKey, string>>>;
export type Lang = keyof typeof catalogs;

/** The page's language is baked into `<html lang>` by the server before first paint; nothing here picks or switches it. */
export function currentLang(): Lang {
  const lang = document.documentElement.lang.toLowerCase().split('-')[0];
  return Object.hasOwn(catalogs, lang) ? lang as Lang : 'en';
}

export function t(key: StringKey, params?: Record<string, string | number>): string {
  const sentence = fillProduct((catalogs[currentLang()] as Partial<Record<StringKey, string>>)[key] ?? en[key], productName(), productId());
  return params === undefined ? sentence : sentence.replace(/\{(\w+)\}/g, (hole, name: string) => String(params[name] ?? hole));
}
