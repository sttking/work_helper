// invariant — what looks like a secret, what runs when it is opened and what changes many files at once is told by name and by
// content, and ordinary business files are not.
//
// Rule: PCF-I6, PCF-I9
import { describe, expect, it } from "vitest";
import { looksSecret, runs, TurnChanges } from "../src/core/pcAsks";

const bytes = (s: string, enc: BufferEncoding = "latin1"): Uint8Array => Buffer.from(s, enc);

describe("a file that looks like a secret", () => {
  it.each([".env", ".env.local", "server.pem", "cert.pfx", "team.kdbx", "비밀번호 모음.xlsx", "server.pem. "])("%s by its name", (n) => {
    expect(looksSecret(n, null)).toBe(true);
  });

  it("by a key in it", () => {
    expect(looksSecret("메모.txt", "-----BEGIN OPENSSH PRIVATE KEY-----\nabc")).toBe(true);
    expect(looksSecret("메모.txt", "키: AKIA" + "ABCDEFGHIJKLMNOP")).toBe(true);
  });

  it.each([
    ["11월 매출.xlsx", null],
    ["암호화 정책.docx", null],
    ["직원.csv", "김하나,900101-1234567,110-234-567890"],
    ["인증서 안내.txt", "-----BEGIN CERTIFICATE-----"],
  ])("not %s", (n, text) => {
    expect(looksSecret(n, text)).toBe(false);
  });
});

describe("a file that runs", () => {
  it.each(["a.exe", "a.BAT", "a.bat.", "a.txt.ps1", "바로 가기.lnk", "a.docm", "a.reg"])("%s by its name", (n) => {
    expect(runs(n, null)).toBe(true);
  });

  it("by its content, under a harmless name", () => {
    expect(runs("a.txt", bytes("MZ\x90"))).toBe(true);
    expect(runs("a.docx", bytes("PK\x03\x04...word/vbaProject.bin"))).toBe(true);
    expect(runs("a.xls", Buffer.concat([Buffer.from([0xd0, 0xcf, 0x11, 0xe0]), bytes("_VBA_PROJECT", "utf16le")]))).toBe(true);
  });

  it("not an ordinary document", () => {
    expect(runs("a.docx", bytes("PK\x03\x04...word/document.xml"))).toBe(false);
    expect(runs("a.txt", bytes("hello"))).toBe(false);
    expect(runs("exe", null)).toBe(false);
  });
});

describe("many files in one turn", () => {
  const files = (n: number, from = 0): string[] => Array.from({ length: n }, (_, i) => `D:\\a\\${from + i}.txt`);

  it("lets ten go and asks at the eleventh, each act counted apart", () => {
    const turn = new TurnChanges();
    expect(turn.asks("delete", files(10))).toBe(false);
    turn.did("delete", files(10));
    expect(turn.asks("delete", files(1, 10))).toBe(true);
    expect(turn.asks("save", files(10))).toBe(false);
  });

  it("asks at once for a larger list, and counts one file once", () => {
    const turn = new TurnChanges();
    expect(turn.asks("move", files(11))).toBe(true);
    turn.did("save", files(10));
    expect(turn.asks("save", ["d:\\A\\0.TXT"])).toBe(false);
  });
});
