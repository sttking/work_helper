import { readFileSync, readdirSync } from "node:fs";
import { describe, expect, it } from "vitest";
import config from "../app.config.ts";
import { CATALOGS, languageOf, wordsFor } from "../src/core/strings.ts";

const file = (path: string) => readFileSync(new URL(`../${path}`, import.meta.url), "utf8");
const holes = (line: string) => (line.match(/\{\w+\}|%\d\$s/g) ?? []).sort();
const { en, ...others } = CATALOGS as Record<string, { shell: Record<string, string>; ios: Record<string, string>; android: Record<string, string> }>;

// invariant — the person's own language wins, and a sentence that is missing in it is said in English.
// Rule: MOB-C9
describe("the shell's language", () => {
  it("is the first of those named that the app has, whatever the region", () => {
    expect(languageOf(null, "ko", "en-US")).toBe("ko");
    expect(languageOf("en", "ko", "ko-KR")).toBe("en");
    expect(languageOf("km-KH", undefined, "ko_KR")).toBe("ko");
    expect(languageOf("constructor", 3, "")).toBe("en");
  });

  it("is English where it has no words", () => {
    expect(wordsFor("km", "Acme").retry).toBe(en!.shell.retry);
  });
});

// invariant — every language says every sentence, with the same values in it.
describe("the words files", () => {
  it("are each in the list", () => {
    expect(readdirSync(new URL("../src/i18n", import.meta.url)).sort()).toEqual(Object.keys(CATALOGS).map((l) => `${l}.json`).sort());
  });

  it.each(Object.keys(others))("%s holds what English holds", (language) => {
    for (const part of ["shell", "ios", "android"] as const) {
      const said = others[language]![part];
      expect(Object.keys(said).sort()).toEqual(Object.keys(en![part]).sort());
      for (const [key, line] of Object.entries(en![part])) expect([key, holes(said[key]!)]).toEqual([key, holes(line)]);
    }
  });

  // Android falls back to the modules' own strings, and Expo writes a file's lines there unescaped.
  it("say what Android's fallback says, in letters its resources take", () => {
    const own = ["push", "update"].flatMap((m) => [...file(`modules/${m}/android/src/main/res/values/strings.xml`).matchAll(/name="(\w+)">(.*)<\/string>/g)]);
    expect(Object.fromEntries(own.map(([, name, line]) => [name, line]))).toEqual(en!.android);
    for (const { android } of Object.values(CATALOGS)) for (const line of Object.values(android)) expect(line).not.toMatch(/['"\\@?&<\n]/);
  });

  it("reach both systems, with English where the phone's language is none of them", () => {
    expect(config.ios?.infoPlist).toMatchObject(en!.ios);
    expect(Object.keys(config.locales ?? {})).toEqual(Object.keys(CATALOGS));
    // Without them the release build's lint stops at every translated line.
    expect(config.plugins).toContainEqual([expect.any(Function), en!.android]);
  });

  it("are the only place with words in another alphabet", () => {
    const code = ["app.config.ts", "src/App.tsx", ...readdirSync(new URL("../src", import.meta.url), { recursive: true }).map((f) => `src/${f}`).filter((f) => /\.tsx?$/.test(f))];
    for (const f of code) expect([f, /[\uac00-\ud7a3]/.test(file(f))]).toEqual([f, false]);
  });
});
