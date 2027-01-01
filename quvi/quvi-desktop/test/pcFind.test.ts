// invariant — a find tells only files that were let through, ends when it is told to, and says what it did not look at.
//
// Rule: PCF-C4, PCF-I17
import { describe, expect, it } from "vitest";
import { find, type Folders, type FindQuery, type Listed, nameMatcher } from "../src/core/pcFind";

const file = (name: string, modified = 0): Listed => ({ name, folder: false, link: false, size: 1, modified });
const folder = (name: string, link = false): Listed => ({ name, folder: true, link, size: 0, modified: 0 });

const DISK: Record<string, Listed[]> = {
  "C:\\Users\\kim\\Desktop": [file("견적서.xlsx", 50), folder("작업"), folder("돌아가기", true), file("비번 보고서.txt")],
  "C:\\Users\\kim\\Desktop\\작업": [file("견적서 최종.xlsx", 90)],
  "C:\\Users": [folder("kim")],
  "C:\\Users\\kim": [folder("Desktop"), folder("closed")],
  "D:\\일": [file("견적서.pdf", 10)],
};
const CLOSED = new Set(["C:\\Users\\kim\\closed", "C:\\Users\\kim\\Desktop\\비번 보고서.txt"]);

function disk(): { at: Folders; listed: string[] } {
  const listed: string[] = [];
  return {
    listed,
    at: {
      list: async (path) => {
        listed.push(path);
        const entries = DISK[path];
        return entries && !CLOSED.has(path) ? { key: path, path, entries } : null;
      },
      file: async (path) => (CLOSED.has(path) ? null : { path, size: 1, modified: 0, onlineOnly: false }),
    },
  };
}

const STARTS = [
  { label: "바탕 화면", folders: ["C:\\Users\\kim\\Desktop"] },
  { label: "나머지", folders: ["C:\\Users", "D:\\일"] },
];
const any: FindQuery = { name: null, after: null, before: null, limit: 50 };
const never = (): boolean => false;
const names = (f: { files: { path: string }[] }): string[] => f.files.map((x) => x.path);

describe("a find", () => {
  it("looks in each folder once, in order, and follows no link", async () => {
    const { at, listed } = disk();
    const found = await find({ ...any, name: "견적서" }, STARTS, at, never);
    expect(names(found)).toEqual(["C:\\Users\\kim\\Desktop\\견적서.xlsx", "C:\\Users\\kim\\Desktop\\작업\\견적서 최종.xlsx", "D:\\일\\견적서.pdf"]);
    expect(found).toMatchObject({ more: false, notLookedAt: [] });
    expect(listed.some((p) => p.includes("돌아가기"))).toBe(false);
  });

  it("does not tell a closed file or what is in a closed folder", async () => {
    const found = await find(any, STARTS, disk().at, never);
    expect(names(found).filter((p) => CLOSED.has(p) || p.includes("closed"))).toEqual([]);
  });

  it("keeps to the dates and the limit", async () => {
    expect(names(await find({ ...any, name: "견적서", after: 40, before: 60 }, STARTS, disk().at, never))).toEqual(["C:\\Users\\kim\\Desktop\\견적서.xlsx"]);
    expect(await find({ ...any, name: "견적서", limit: 2 }, STARTS, disk().at, never)).toMatchObject({ more: true, notLookedAt: ["바탕 화면", "나머지"].slice(1) });
  });

  it("names what it had not looked at when its time was over", async () => {
    let asked = 0;
    const found = await find(any, STARTS, disk().at, () => ++asked > 2);
    expect(found.notLookedAt).toEqual(["바탕 화면", "나머지"]);
    expect(found.files.length).toBeGreaterThan(0);
  });
});

describe("a name asked for", () => {
  it.each([
    ["견적서 최종", "2025 최종 견적서.xlsx", true],
    ["견적서 최종", "견적서.xlsx", false],
    ["*.XLSX", "a.xlsx", true],
    ["*.xlsx", "a.xlsx.lnk", false],
    ["보고서", "보고서.hwp".normalize("NFD"), true],
    ["a.c", "abc", false],
    ["(1)", "계약 (1).pdf", true],
  ])("%s ~ %s: %s", (asked, name, is) => {
    expect(nameMatcher(asked)(name)).toBe(is);
  });
});
