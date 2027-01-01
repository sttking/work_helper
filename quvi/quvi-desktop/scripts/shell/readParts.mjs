// Reads the scripts of test/fixtures/psParts.json again with a real PowerShell and writes back what it read. To add one, put
// {"want":"auto"|"ask","script":"…"} into the file and run: node --experimental-strip-types scripts/shell/readParts.mjs [powershell.exe]
import { spawn } from "node:child_process";
import { readFileSync, writeFileSync } from "node:fs";
import { availableParallelism } from "node:os";

const file = new URL("../../test/fixtures/psParts.json", import.meta.url);
const source = readFileSync(new URL("../../src/core/powershellRules.ts", import.meta.url), "utf8");
const lines = /export const READER = \[([\s\S]*?)\n\]\.join/.exec(source)[1];
const reader = new Function(`return [${lines}]`)().join("\n");
const program = process.argv[2] ?? "powershell.exe";

const read = (script) =>
  new Promise((done, fail) => {
    const p = spawn(program, ["-NoProfile", "-NonInteractive", "-Command", reader]);
    let out = "";
    p.stdout.on("data", (d) => (out += d));
    p.on("error", fail);
    p.on("close", () => done(JSON.parse(out || "null")));
    p.stdin.end(script);
  });

const cases = JSON.parse(readFileSync(file, "utf8"));
let next = 0;
await Promise.all(
  Array.from({ length: Math.min(4, availableParallelism()) }, async () => {
    while (next < cases.length) {
      const c = cases[next++];
      c.parts = await read(c.script);
    }
  }),
);
writeFileSync(file, `[\n${cases.map((c) => JSON.stringify(c)).join(",\n")}\n]\n`);
