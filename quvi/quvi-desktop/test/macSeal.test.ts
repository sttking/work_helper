// The macOS app made on Linux: the stand-in for lipo, and the check that the finished app's seal is whole (scripts/macSeal.mjs).
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
// @ts-expect-error a build script, without types
import { checkBundle } from "../scripts/macSeal.mjs";

const X64 = 0x01000007;
const ARM64 = 0x0100000c;
const sha256 = (data: Buffer | string) => createHash("sha256").update(data).digest();
const u32 = (...values: number[]) => {
  const b = Buffer.alloc(4 * values.length);
  values.forEach((v, i) => b.writeUInt32BE(v, 4 * i));
  return b;
};
const blob = (magic: number, body: Buffer) => Buffer.concat([u32(magic, body.length + 8), body]);

/** A program of one architecture, three pages of code and an ad-hoc signature over them and `infoPlist` and `resources`. */
function program(cpu: number, id: string, infoPlist: Buffer, resources: Buffer, flags = 2): Buffer {
  const limit = 3 * 4096;
  const name = Buffer.from(`${id}\0`);
  const parts: [number, Buffer][] = [
    [2, blob(0xfade0c01, u32(0))],
    [5, blob(0xfade7171, Buffer.from("<plist/>"))],
    [7, blob(0xfade7172, Buffer.from("der"))],
  ];
  const hashes = 88 + name.length + 7 * 32;
  const directory = Buffer.alloc(hashes + 3 * 32);
  const size = 12 + 8 * 4 + directory.length + parts.reduce((n, [, p]) => n + p.length, 0);
  const code = Buffer.alloc(limit, cpu & 0xff);
  // mach_header_64, then __LINKEDIT and LC_CODE_SIGNATURE
  [0xfeedfacf, cpu, 0, 2, 2, 72 + 16, 0, 0].forEach((v, i) => code.writeUInt32LE(v, 4 * i));
  code.fill(0, 32, 120);
  code.writeUInt32LE(0x19, 32);
  code.writeUInt32LE(72, 36);
  code.write("__LINKEDIT", 40);
  code.writeBigUInt64LE(BigInt(limit), 72);
  code.writeBigUInt64LE(BigInt(size), 80);
  [0x1d, 16, limit, size].forEach((v, i) => code.writeUInt32LE(v, 104 + 4 * i));

  u32(0xfade0c02, directory.length, 0x20400, flags, hashes, 88, 7, 3, limit).copy(directory);
  Buffer.from([32, 2, 0, 12]).copy(directory, 36);
  name.copy(directory, 88);
  for (const [slot, part] of [[1, infoPlist], [3, resources], ...parts] as [number, Buffer][]) sha256(part).copy(directory, hashes - 32 * slot);
  for (let i = 0; i < 3; i++) sha256(code.subarray(4096 * i, 4096 * (i + 1))).copy(directory, hashes + 32 * i);
  let at = 12 + 8 * 4;
  const index: number[] = [];
  for (const [slot, part] of [[0, directory], ...parts] as [number, Buffer][]) {
    index.push(slot, at);
    at += part.length;
  }
  return Buffer.concat([code, u32(0xfade0cc0, size, 4, ...index), directory, ...parts.map(([, p]) => p)]);
}

let dir: string;
let app: string;
const lipo = (...args: string[]) => execFileSync(process.execPath, [path.resolve(__dirname, "../scripts/linux/lipo"), ...args], { stdio: "pipe" });

beforeEach(() => {
  dir = fs.mkdtempSync(path.join(os.tmpdir(), "mac-seal-"));
  app = path.join(dir, "quring.app");
});
afterEach(() => fs.rmSync(dir, { recursive: true, force: true }));

function makeApp(flags?: number): void {
  const at = (name: string) => path.join(app, "Contents", name);
  for (const d of ["MacOS", "Resources", "_CodeSignature"]) fs.mkdirSync(at(d), { recursive: true });
  const info = Buffer.from("<plist><dict><key>CFBundleIdentifier</key><string>com.daquv.quring</string><key>CFBundleExecutable</key><string>quring</string></dict></plist>");
  fs.writeFileSync(at("Info.plist"), info);
  fs.writeFileSync(at("Resources/app.asar"), "the app");
  fs.symlinkSync("app.asar", at("Resources/link"));
  const resources = Buffer.from(`<plist><dict><key>files</key><dict/><key>files2</key><dict>
    <key>Resources/app.asar</key><dict><key>hash2</key><data>${sha256("the app").toString("base64")}</data></dict>
    <key>Resources/link</key><dict><key>symlink</key><string>app.asar</string></dict></dict>
    <key>rules2</key><dict><key>^.*</key><true/><key>^Info\\.plist$</key><dict><key>omit</key><true/><key>weight</key><real>20</real></dict></dict></dict></plist>`);
  fs.writeFileSync(at("_CodeSignature/CodeResources"), resources);
  const [a, b] = [path.join(dir, "x64"), path.join(dir, "arm64")];
  fs.writeFileSync(a, program(X64, "com.daquv.quring", info, resources, flags));
  fs.writeFileSync(b, program(ARM64, "com.daquv.quring", info, resources, flags));
  lipo(a, b, "-create", "-output", at("MacOS/quring"));
}

describe("scripts/linux/lipo", () => {
  it("puts both parts whole on 16 KB borders, Intel first whatever the order", () => {
    makeApp();
    const [x64, arm64, out] = ["x64", "arm64", "out"].map((n) => path.join(dir, n)) as [string, string, string];
    lipo(arm64, x64, "-create", "-output", out);
    const [joined, first, second] = [out, x64, arm64].map((f) => fs.readFileSync(f)) as [Buffer, Buffer, Buffer];
    const [at1, at2] = [16384, 32768];
    expect(joined.subarray(0, 48)).toEqual(u32(0xcafebabe, 2, X64, 0, at1, first.length, 14, ARM64, 0, at2, second.length, 14));
    expect(joined.subarray(at1, at1 + first.length).equals(first)).toBe(true);
    expect(joined.subarray(at2).equals(second)).toBe(true);
  });

  it("refuses one architecture twice, and any other use", () => {
    makeApp();
    const x64 = path.join(dir, "x64");
    expect(() => lipo(x64, x64, "-create", "-output", path.join(dir, "out"))).toThrow(/same architecture twice/);
    expect(() => lipo("-info", x64)).toThrow(/only takes/);
  });
});

describe("macSeal", () => {
  it("finds a sealed app whole, for both architectures", () => {
    makeApp();
    expect(checkBundle(app)).toHaveLength(2);
  });

  it("refuses flags beside ad-hoc", () => {
    makeApp(0x10002);
    expect(() => checkBundle(app)).toThrow(/flags 0x10002/);
  });

  const broken: [string, RegExp, (contents: string) => void][] = [
    ["a changed byte of the program", /page 1 is not what was signed/, (c) => {
      const file = path.join(c, "MacOS/quring");
      const data = fs.readFileSync(file);
      data[32768 + 5000]! ^= 1;
      fs.writeFileSync(file, data);
    }],
    ["a changed file", /not the file that was sealed/, (c) => fs.writeFileSync(path.join(c, "Resources/app.asar"), "another")],
    ["a file on no list", /on no list/, (c) => fs.writeFileSync(path.join(c, "Resources/more"), "")],
    ["a missing file", /not there/, (c) => fs.rmSync(path.join(c, "Resources/link"))],
    ["a link that points elsewhere", /a link to/, (c) => {
      fs.rmSync(path.join(c, "Resources/link"));
      fs.symlinkSync("/etc/passwd", path.join(c, "Resources/link"));
    }],
    ["a changed Info.plist", /part 1 of the signature/, (c) => fs.appendFileSync(path.join(c, "Info.plist"), "\n")],
    ["a changed list of files", /part 3 of the signature/, (c) => fs.appendFileSync(path.join(c, "_CodeSignature/CodeResources"), "\n")],
    ["something beside Contents", /beside Contents/, (c) => fs.writeFileSync(path.join(c, "../more"), "")],
  ];
  it.each(broken)("refuses %s", (_what, why, breakIt) => {
    makeApp();
    breakIt(path.join(app, "Contents"));
    expect(() => checkBundle(app)).toThrow(why);
  });
});
