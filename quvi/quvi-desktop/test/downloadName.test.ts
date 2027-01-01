import { describe, expect, it } from "vitest";
import { freeName, numbered, safeFileName } from "../src/core/downloadName";

describe("a download's file name", () => {
  it("keeps the server's name, made safe for Windows and macOS", () => {
    expect(safeFileName("신규고객_2026-W44.xlsx")).toBe("신규고객_2026-W44.xlsx");
    expect(safeFileName("../../etc/passwd")).toBe("passwd");
    expect(safeFileName("..\\..\\boot.ini")).toBe("boot.ini");
    expect(safeFileName('a<b>:c"|?*.txt')).toBe("a_b__c____.txt");
    expect(safeFileName("report. ")).toBe("report");
    expect(safeFileName("CON.txt")).toBe("_CON.txt");
    expect(safeFileName("")).toBe("download");
    expect(safeFileName("..")).toBe("download");
  });
  it("numbers a taken name before its ending, as Chrome does", () => {
    expect(numbered("a.pdf", 1)).toBe("a (1).pdf");
    expect(numbered("a", 2)).toBe("a (2)");
    expect(numbered(".env", 1)).toBe(".env (1)");
    expect(numbered("pkg.tar.gz", 1)).toBe("pkg (1).tar.gz");
    const taken = new Set(["a.pdf", "a (1).pdf"]);
    expect(freeName("a.pdf", (c) => taken.has(c))).toBe("a (2).pdf");
    expect(freeName("b.pdf", (c) => taken.has(c))).toBe("b.pdf");
  });
});
