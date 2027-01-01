// invariant — a file is judged by what was really opened: no other name of a closed place reaches it, and what cannot be
// told is closed. The cases are the file helper's too.
//
// Rule: PCF-I2, PCF-I3, PCF-I4, PCF-I5, PCF-I7
import { describe, expect, it } from "vitest";
import cases from "../contracts/fixtures/pc-places.cases.json";
import { closedWhy, closedWhyWhole, holdFor, type Lists, type OpenedFile, refusedForm, type ThisPc } from "../src/core/pcPlaces";

const pc: ThisPc = cases.pc;
const lists: Lists = cases.lists;
const folder = (finalPath: string): OpenedFile => ({ finalPath, names: [finalPath], ids: null });

describe("a path the agent gives", () => {
  it.each(cases.forms)("$path → refused: $refused", ({ path, refused }) => {
    expect(refusedForm(path, pc)).toBe(refused);
  });
});

describe("the file that was opened", () => {
  it.each(cases.places)("$what → $closed", ({ finalPath, names, ids, closed }) => {
    expect(closedWhy({ finalPath, names, ids }, pc, lists)).toBe(closed);
  });

  it("keeps an always-closed place closed with both lists empty", () => {
    expect(closedWhy(folder("C:\\Users\\kim\\.ssh\\id"), pc, { person: [], deployment: [] })).toBe("always");
  });

  it("does not move or delete a folder that has a closed place in it", () => {
    expect(closedWhyWhole(folder("C:\\Users\\kim\\Documents"), [], pc, lists)).toBe("holds-closed");
    expect(closedWhyWhole(folder("C:\\Users"), [], pc, lists)).toBe("holds-closed");
    expect(closedWhyWhole(folder("C:\\Users\\kim\\Desktop\\old"), [folder("C:\\Users\\kim\\Desktop\\old\\a.txt")], pc, lists)).toBeNull();
  });

  it.each<[string, OpenedFile[] | null]>([
    ["a certificate folder", [folder("D:\\backup\\2025"), folder("D:\\backup\\2025\\NPKI")]],
    ["a closed folder under a new name", [{ ...folder("D:\\backup\\옛것"), ids: ["vol2:10"] }]],
    ["a second name of a closed file", [{ finalPath: "D:\\backup\\a.xlsx", names: ["D:\\backup\\a.xlsx", "D:\\인사\\평가.xlsx"], ids: null }]],
    ["something that could not be read", null],
  ])("nor one with %s deeper in it", (_what, inside) => {
    expect(closedWhyWhole(folder("D:\\backup"), inside, pc, lists)).toBe("holds-closed");
  });
});

describe("what the system is told to hold the helper to", () => {
  const hold = holdFor(
    [
      { root: "C:\\", names: ["Users", "Windows", "Program Files", "$Recycle.Bin", "work"] },
      { root: "D:\\", names: ["인사", "공용", "NPKI", "System Volume Information"] },
    ],
    [
      { root: "C:\\Users", names: ["kim", "lee", "Public"] },
      { root: "C:\\Users\\kim", names: ["Desktop", "Documents", ".ssh", ".gitconfig", "NTUSER.DAT", "AppData"] },
    ],
    pc,
    lists,
  );

  it("opens each folder under a drive, never a drive, and none that is closed", () => {
    expect(hold.readOnly).toEqual(["C:\\Users", "C:\\work", "D:\\공용"]);
  });

  it("names every closed place that lies under an opened folder", () => {
    expect(hold.denied).toEqual(expect.arrayContaining(["C:\\Users\\kim\\AppData", "C:\\Users\\kim\\Documents\\감사", "D:\\인사", "\\\\files\\team\\급여"]));
  });

  it("names what is closed in the homes, and nothing else there", () => {
    expect(hold.denied.filter((d) => d.startsWith("C:\\Users")).sort()).toEqual(
      ["AppData", ".gitconfig", ".ssh", "Documents\\감사", "NTUSER.DAT"].map((n) => `C:\\Users\\kim\\${n}`).concat("C:\\Users\\lee").sort(),
    );
  });

  it("opens nothing inside a closed place, which would open it", () => {
    for (const o of hold.readOnly) expect(closedWhy(folder(o), pc, lists)).toBeNull();
  });
});
