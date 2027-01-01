// The words of the shell's own few screens. Everything else on the screen is the server's. `{product}` is the product's name.
//
// A language is one file of src/i18n and its line here. The file also holds what iOS and Android say for the app (app.config.ts).
import en from "../i18n/en.json" with { type: "json" };
import ko from "../i18n/ko.json" with { type: "json" };

export type Words = typeof en.shell;

export const CATALOGS: Record<string, { shell: Partial<Words>; ios: Record<string, string>; android: Record<string, string> }> = { en, ko };

/** The first of these language tags that the app has words in, or English. */
export function languageOf(...tags: unknown[]): string {
  for (const tag of tags) {
    const language = typeof tag === "string" ? tag.toLowerCase().split(/[-_]/)[0]! : "";
    if (Object.hasOwn(CATALOGS, language)) return language;
  }
  return "en";
}

export function wordsFor(language: string, product: string): Words {
  const words: Words = { ...en.shell, ...CATALOGS[language]?.shell };
  return Object.fromEntries(Object.entries(words).map(([key, line]) => [key, line.replaceAll("{product}", () => product)])) as Words;
}
