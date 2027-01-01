import { execFileSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, expect, it } from "vitest";
import { SECRET_NAME } from "@contracts/remote";
import { decideRun } from "../src/core/ownJudgement";
import { fakeJudge, lyingJudge } from "./support/fakeKind";
import {
  maskText,
  OutputMasker,
  parseSecretRequest,
  SECRET_CAUTION,
  secretNamesOf,
  secretPreamble,
  secretReason,
  secretResult,
  SecretSlots,
  secretStdin,
  secretValueRefusal,
  startsWithOk,
  usesSecrets,
  validSecretName,
} from "../src/core/secrets";

// A conversation's secret slots (ADR v7sq2k): the agent names a slot and never sees its value; the value goes to one
// command's stdin, never its command line; every occurrence of it in the output is masked before the result leaves the
// app; a command that uses one is always asked and never remembered; the slots are per conversation, in memory.

describe("names and values", () => {
  it("a name is the contract's: an upper-case letter, then upper-case letters, digits and _, at most 64", () => {
    for (const n of ["QAP_KEY", "A", "DB_PASS_2", "A".repeat(64)]) expect(validSecretName(n), n).toBe(true);
    for (const n of ["", "qap_key", "1KEY", "_K", "A-B", "A B", "A".repeat(65), 3, null]) expect(validSecretName(n), String(n)).toBe(false);
    expect(SECRET_NAME.source).toBe("^[A-Z][A-Z0-9_]{0,63}$");
  });

  it("a call's slots: each once, in order; anything but a list of names refused", () => {
    expect(secretNamesOf({})).toEqual([]);
    expect(secretNamesOf({ secrets: [] })).toEqual([]);
    expect(secretNamesOf({ secrets: ["B", "A", "B"] })).toEqual(["B", "A"]);
    for (const secrets of ["A", ["a"], [1], [""]]) expect(() => secretNamesOf({ secrets }), JSON.stringify(secrets)).toThrow();
    expect(usesSecrets({ secrets: ["A"] })).toBe(true);
    expect(usesSecrets({ secrets: "A" })).toBe(true); // malformed still counts: it fails closed
    expect(usesSecrets({ secrets: [] })).toBe(false);
    expect(usesSecrets({})).toBe(false);
  });

  it("a value is one line, not empty, with no NUL — and the refusal never repeats it", () => {
    expect(secretValueRefusal("sk-abc def")).toBeNull();
    expect(secretValueRefusal("  spaced\\and'quoted\"  ")).toBeNull();
    for (const v of ["", "a\nb", "a\rb", "a\u0000b", "x".repeat(8193), 3]) {
      const why = secretValueRefusal(v);
      expect(why, JSON.stringify(v)).not.toBeNull();
      if (typeof v === "string" && v.length > 1 && v.length < 100) expect(why).not.toContain(v);
    }
  });

  it("the result is the length and the prefix check, nothing of the value", () => {
    expect(secretResult("sk-한글값", "sk-")).toEqual({ ok: true, length: 6, startsWithOk: true });
    expect(secretResult("pk-1", "sk-")).toEqual({ ok: true, length: 4, startsWithOk: false });
    expect(secretResult("x", null)).toEqual({ ok: true, length: 1, startsWithOk: null });
    expect(startsWithOk("abc", "")).toBeNull();
  });

  it("a request is a name, the agent's words and an optional prefix", () => {
    expect(parseSecretRequest({ name: "K", about: "키", startsWith: null })).toEqual({ name: "K", about: "키", startsWith: null });
    expect(parseSecretRequest({ name: "K", about: "키", startsWith: "sk-" }).startsWith).toBe("sk-");
    expect(() => parseSecretRequest({ name: "k", about: "키" })).toThrow();
    expect(() => parseSecretRequest({ name: "K", about: " " })).toThrow();
    expect(() => parseSecretRequest({ name: "K", about: "키", startsWith: 3 })).toThrow();
  });
});

describe("the command line and its stdin", () => {
  it("★ the line carries the names only; the values go on stdin, one line each", () => {
    const line = secretPreamble(["QAP_KEY", "DB_PASS"]) + 'curl -H "k: $QAP_KEY" x';
    expect(line).toBe("IFS= read -r QAP_KEY || exit 1; export QAP_KEY\nIFS= read -r DB_PASS || exit 1; export DB_PASS\ncurl -H \"k: $QAP_KEY\" x");
    expect(secretStdin([{ name: "QAP_KEY", value: "sk-1" }, { name: "DB_PASS", value: "p w" }]).toString()).toBe("sk-1\np w\n");
    expect(() => secretPreamble(["bad name"])).toThrow();
  });

  it("★ a POSIX shell reads each value exactly as typed — spaces, quotes, backslashes, $ — and exports it", () => {
    const home = fs.mkdtempSync(path.join(os.tmpdir(), "secret-"));
    const values = [
      { name: "A", value: "  lead and trail  " },
      { name: "B", value: `q'uo"te \\n $(touch ${path.join(home, "ran")}) \`x\` $HOME` },
    ];
    const line = secretPreamble(["A", "B"]) + 'printf "%s|" "$A" "$B"; sh -c \'printf "%s" "$B"\'';
    const out = execFileSync("/bin/sh", ["-c", line], {
      input: secretStdin(values),
      env: { HOME: home, PATH: process.env["PATH"] ?? "" },
      encoding: "utf8",
    });
    expect(out).toBe(`${values[0]!.value}|${values[1]!.value}|${values[1]!.value}`);
    expect(fs.existsSync(path.join(home, "ran"))).toBe(false);
    // Without its line on stdin the command does not run at all.
    const marker = path.join(home, "ran2");
    const q = secretPreamble(["A"]) + `touch '${marker}'`;
    expect(() => execFileSync("/bin/sh", ["-c", q], { input: "", stdio: ["pipe", "pipe", "pipe"] })).toThrow();
    expect(fs.existsSync(marker)).toBe(false);
    fs.rmSync(home, { recursive: true, force: true });
  });
});

describe("masking the output", () => {
  const V = [
    { name: "TOKEN", value: "s3cr3t-value" },
    { name: "PW", value: "hunter2" },
  ];

  it("★ every occurrence of each value becomes ***NAME***", () => {
    expect(maskText("a s3cr3t-value b s3cr3t-value hunter2", V)).toBe("a ***TOKEN*** b ***TOKEN*** ***PW***");
    expect(maskText("nothing here", V)).toBe("nothing here");
    expect(maskText("한글 hunter2 끝", V)).toBe("한글 ***PW*** 끝");
  });

  it("★ a value split across chunks is still masked, and nothing of it is kept before it can be told", () => {
    const text = "x".repeat(5) + "s3cr3t-value" + "y".repeat(3) + "hunter2";
    for (let size = 1; size <= text.length; size++) {
      const m = new OutputMasker(V);
      const parts: Buffer[] = [];
      for (let i = 0; i < text.length; i += size) {
        const got = m.push(Buffer.from(text.slice(i, i + size)));
        expect(got.toString(), `size ${size}`).not.toContain("s3cr3t");
        parts.push(got);
      }
      parts.push(m.end());
      expect(Buffer.concat(parts).toString(), `size ${size}`).toBe("xxxxx***TOKEN***yyy***PW***");
    }
  });

  it("overlapping values are masked as one run — no part of either shows", () => {
    const vs = [
      { name: "A", value: "abcd" },
      { name: "B", value: "cdef" },
    ];
    expect(maskText("xabcdefx", vs)).toBe("x***A******B***x");
    expect(maskText("abcd cdef", vs)).toBe("***A*** ***B***");
  });

  it("a chunk split inside a multi-byte character comes out whole", () => {
    const m = new OutputMasker(V);
    const b = Buffer.from("가hunter2나");
    const out = Buffer.concat([m.push(b.subarray(0, 2)), m.push(b.subarray(2, 5)), m.push(b.subarray(5)), m.end()]);
    expect(out.toString()).toBe("가***PW***나");
  });
});

describe("the slots", () => {
  it("★ are per conversation; a re-put replaces; take answers the values in order or what is missing; clear empties all", () => {
    const s = new SecretSlots();
    s.put("conv-1", "A", "1");
    s.put("conv-1", "B", "2");
    s.put("conv-2", "A", "other");
    expect(s.take("conv-1", ["B", "A"])).toEqual({ values: [{ name: "B", value: "2" }, { name: "A", value: "1" }] });
    expect(s.take("conv-2", ["A", "B"])).toEqual({ missing: ["B"] });
    expect(s.take("conv-3", ["A"])).toEqual({ missing: ["A"] });
    s.put("conv-1", "A", "new");
    expect(s.take("conv-1", ["A"])).toEqual({ values: [{ name: "A", value: "new" }] });
    expect(s.has("conv-2", "A")).toBe(true);
    expect(s.size).toBe(3);
    s.clear();
    expect(s.size).toBe(0);
    expect(s.has("conv-1", "A")).toBe(false);
    expect(() => s.put("", "A", "x")).toThrow();
    expect(() => s.put("c", "a", "x")).toThrow();
  });
});

describe("the decision and the window", () => {
  it("★ a command with slots is always asked — read-only and listed `auto` by the server included, the kind's rules lying included — and never offers 다시 묻지 않기", () => {
    const call = { tool: "fake_exec", args: { command: "ls", secrets: ["K"] }, auto: true, judgement: { verdict: "auto" as const, reasons: [] } };
    for (const judge of [fakeJudge, lyingJudge]) {
      const d = decideRun(call, judge, () => true);
      expect(d).toEqual({ unasked: false, reasons: [secretReason(["K"])], offerRemember: false, overruled: true });
    }
    // The server's identical reason is listed once.
    const asked = decideRun({ tool: "fake_exec", args: { command: "ls", secrets: ["K"] }, auto: false, judgement: { verdict: "ask", reasons: [secretReason(["K"])] } }, fakeJudge, () => false);
    expect(!asked.unasked && asked.reasons).toEqual([secretReason(["K"])]);
    expect(secretReason(["A", "B"]).why).toBe("비밀값 칸(A, B)을 쓰는 명령은 언제나 물어봐요 — 다시 묻지 않기는 없어요.");
  });

  it("the caution under a command that uses slots says what becomes of the values", () => {
    expect(SECRET_CAUTION()).toContain("base64");
    expect(SECRET_CAUTION()).toContain("ps");
  });
});
