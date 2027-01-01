import { readdirSync, readFileSync, statSync } from "node:fs";
import path from "node:path";
import { transformSync } from "esbuild";
import { afterEach, describe, expect, it, vi } from "vitest";
import { dateTime, firstLanguage, inLanguage, isSaid, type Key, LANGUAGES, say, setLanguage } from "../src/core/i18n";
import { decideRun } from "../src/core/ownJudgement";
import en from "../src/i18n/en.json";

// Everything the app itself says stands in the words files, in every language; the code and the pages only name it. A sentence left in
// the code is one a person of another language cannot read — on the approval window, one they press on without knowing what it says.

const ROOT = path.join(__dirname, "..");
const files = (dir: string): string[] =>
  readdirSync(path.join(ROOT, dir)).flatMap((f) => (statSync(path.join(ROOT, dir, f)).isDirectory() ? files(`${dir}/${f}`) : [`${dir}/${f}`]));
const words = (l: string) => JSON.parse(readFileSync(path.join(ROOT, `src/i18n/${l}.json`), "utf8")) as Record<string, string>;
const HANGUL = /\p{Script=Hangul}/u;
const holes = (s: string) => [...new Set([...s.matchAll(/\{(\w+)/g)].map((m) => m[1]))].sort();

afterEach(() => void setLanguage("ko"));

// Rule: SHL-C33
describe("the words files", () => {
  it("★ say every sentence in every language the app ships, with the same values in it", () => {
    for (const l of LANGUAGES) {
      const other = words(l);
      expect(Object.keys(other), l).toEqual(Object.keys(en));
      for (const [k, v] of Object.entries(en)) expect([k, holes(other[k]!)], l).toEqual([k, holes(v)]);
    }
  });

  it("★ hold no Korean outside the Korean one", () => {
    for (const l of LANGUAGES.filter((x) => x !== "ko")) expect(Object.entries(words(l)).filter(([, v]) => HANGUL.test(v)), l).toEqual([]);
  });

  it("are all that says anything: no page and no code holds Korean words of its own", () => {
    // What these compare with or make are documents and folder names of people, not what the app says.
    const READS = ["pcLook", "pcSuggest", "pcAsks", "pcOffer", "pcHoldMadeUp"].map((f) => `src/core/${f}.ts`);
    const found: string[] = [];
    for (const f of files("src").filter((x) => x.endsWith(".ts") && !READS.includes(x))) {
      // Without its comments.
      const code = transformSync(readFileSync(path.join(ROOT, f), "utf8"), { loader: "ts", charset: "utf8", minifyWhitespace: true }).code;
      found.push(...[...code.matchAll(/.{0,40}\p{Script=Hangul}+/gu)].map(([around]) => `${f}: ${around}`));
    }
    for (const f of files("static").filter((x) => x.endsWith(".html"))) if (HANGUL.test(readFileSync(path.join(ROOT, f), "utf8").replace(/<!--[\s\S]*?-->/g, ""))) found.push(f);
    expect(found).toEqual([]);
  });

  it("hold every sentence a page names, with the values the page puts in it", () => {
    for (const f of files("static").filter((x) => x.endsWith(".html"))) {
      const page = readFileSync(path.join(ROOT, f), "utf8");
      for (const [, key] of page.matchAll(/ data-t(?:-[a-z-]+)?="([^"]*)"/g)) expect(en, f).toHaveProperty([key!]);
      const put = [...page.matchAll(/ data-in="(\w+)"/g)].map((m) => m[1]).sort();
      const wanted = [...page.matchAll(/ data-t="([^"]*)"/g)].flatMap(([, k]) => holes(en[k as Key])).filter((h) => h !== "product" && h !== "NNNN").sort();
      expect([f, wanted]).toEqual([f, put]);
    }
  });
});

describe("a sentence", () => {
  it("takes its values as they are: one that holds a hole of its own is not filled", () => {
    setLanguage("en");
    expect(say("rule.firewall", { name: "{product} {name}" })).toBe("{product} {name} changes firewall rules.");
    expect([1, 2].map((n) => say("pc.files", { n }))).toEqual(["1 file", "2 files"]);
  });

  it("is said in the first language named that the app has", () => {
    expect(firstLanguage([undefined, "fr-FR", "en_GB", "ko"])).toBe("en");
    expect(firstLanguage(["", 1, "ja"])).toBeNull();
    expect(setLanguage("fr")).toBe(false);
  });
});

describe("a time", () => {
  it("★ is not written in Korean on the English app of a Korean PC, and stays as the PC writes it otherwise", () => {
    const real = Date.prototype.toLocaleString;
    const pc = (locale: string, app: string) => {
      setLanguage(app);
      vi.spyOn(Intl.DateTimeFormat.prototype, "resolvedOptions").mockReturnValue({ locale } as Intl.ResolvedDateTimeFormatOptions);
      vi.spyOn(Date.prototype, "toLocaleString").mockImplementation(function (this: Date, l?: unknown) { return real.call(this, (l as string | undefined) ?? locale); });
      const text = dateTime("2026-12-30T06:00:00Z");
      vi.restoreAllMocks();
      return text;
    };
    expect(pc("ko-KR", "en")).not.toMatch(HANGUL);
    expect(pc("ko-KR", "ko")).toMatch(HANGUL);
    expect(pc("en-US", "ko")).toMatch(/[AP]M/);
    expect(pc("de-DE", "en")).toMatch(/^30\./);
  });
});

describe("the approval window's reasons", () => {
  it("★ stand once, in the person's language, though the server says them in another", () => {
    const why = () => say("rule.packages", { name: "npm" });
    const judge = { judge: () => ({ verdict: "ask" as const, reasons: [{ part: "npm i", why: why(), source: "base" as const }] }), rememberable: () => null };
    const always = () => say("rule.alwaysAsk", { pattern: "prod" });
    const server = inLanguage("ko", () => [{ part: "npm i", why: why(), source: "base" as const }, { part: "prod", why: always(), source: "always-ask" as const }]);
    setLanguage("en");
    const d = decideRun({ tool: "ssh_exec", args: { command: "npm i prod" }, judgement: { verdict: "ask", reasons: server } }, judge, () => false);
    expect(d.unasked === false && d.reasons.map((r) => r.why)).toEqual([why(), always()]);
    expect(isSaid("rule.alwaysAsk", server[1]!.why, { pattern: "prod" })).toBe(true);
  });
});
