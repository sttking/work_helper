import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { judgeBash } from "../src/core/bashRules";
import { judgePowershell, psParts, readsMore } from "../src/core/powershellRules";
import { headAndTail, outputs, wayNow, waysOf } from "../src/core/pcShell";

// invariant: a command that deletes, installs, changes settings, stops something or runs code the app cannot read is asked about,
// however it is written, and one that looks or makes files is not. What cannot be read whole is asked about. The parts of the
// PowerShell scripts were read by a real PowerShell (scripts/shell/readParts.mjs).
// Rule: PCU-I6

const cases = JSON.parse(readFileSync(new URL("./fixtures/psParts.json", import.meta.url), "utf8")) as { want: "ask" | "auto"; script: string; parts: unknown }[];

describe("PowerShell", () => {
  it.each(cases.map((c) => [c.want, c.script, c.parts] as const))("★ %s: %s", (want, script, parts) => {
    const j = judgePowershell(script, psParts(JSON.stringify(parts)));
    expect(j.verdict, JSON.stringify(j.reasons)).toBe(want);
    for (const r of j.reasons) expect(script).toContain(r.part);
  });

  it("★ asks about what the reader did not give whole", () => {
    for (const said of ["", "null", "{}", '{"errors":0}', '{"errors":0,"commands":[{"t":1}],"calls":[],"writes":[],"types":[],"sets":[],"functions":[]}']) {
      expect(judgePowershell("ls", psParts(said)).verdict).toBe("ask");
    }
  });

  it("★ is not even read when reading would load a file", () => {
    expect(readsMore("using module .\\a.psm1")).toBe(true);
    expect(readsMore("USING <# #> assembly a.dll")).toBe(true);
    expect(readsMore("Configuration X { Import-DscResource -ModuleName a }")).toBe(true);
    expect(readsMore("Get-ChildItem | sort Name")).toBe(false);
  });
});

describe("bash", () => {
  const verdict = (script: string) => judgeBash(script, "/Users/me", "/Users/me").verdict;

  it.each([
    "ls -la ~/Desktop", "echo hi > ~/Desktop/a.txt", 'for f in *.txt; do wc -l "$f"; done', "brew list", "defaults read com.a", "open -a Safari", "sips -Z 100 a.png",
    "python3 --version", "git status", "git log --grep secret", "jq .data.key a.json", "cat .github/a.yml", "/usr/bin/sw_vers", "mkdir -p ~/x && cp a ~/x/", "grep -r 'x' . | head",
  ])("runs %s", (script) => expect(verdict(script)).toBe("auto"));

  it.each([
    "rm a", "sudo ls", "echo hi > ~/.zshrc", "brew install jq", "osascript -e 'x'", "defaults write a b 1", "launchctl load x", "bash a.sh", "./a.sh", "ls; python3 a.py", "X=1 brew install a",
    "security find-generic-password -w x", "diskutil eraseDisk x", "trash a", "$X a", "git push", "ls | xargs trash", "npm install",
    "cat ~/.ssh/id_rsa", "base64 < ~/.aws/credentials", "cat .env", "cat server.pem", "cd ~/.kube && cat config",
  ])("★ asks about %s", (script) => expect(verdict(script)).toBe("ask"));

  it("does not speak of a server's box", () => {
    for (const r of judgeBash("git push", "/Users/me", "/Users/me").reasons) expect(r.why).not.toContain("박스");
  });
});

describe("how a grant is asked", () => {
  it("★ is what the person chose, unless the deployment holds its own", () => {
    expect(waysOf({ ask: "risky", held: false })).toEqual(["risky", "never", "always"]);
    expect(waysOf({ ask: "risky", held: true })).toEqual(["risky", "always"]);
    expect(wayNow("never", { ask: "risky", held: false, blocked: true })).toBe("never");
    expect(wayNow("never", { ask: "risky", held: true, blocked: true })).toBe("risky");
    expect(wayNow("always", { ask: "risky", held: true, blocked: true })).toBe("always");
  });
});

describe("the outputs", () => {
  it("fit an answer, however their text grows as JSON", () => {
    for (const s of ["a".repeat(100_000), "\u0001".repeat(50_000), "가".repeat(50_000), "\\\"\n".repeat(20_000)]) {
      const o = outputs(s, s);
      expect(Buffer.byteLength(JSON.stringify(o))).toBeLessThan(16_000);
      expect(o.cut).toBe(true);
    }
    expect(outputs("a", "")).toEqual({ stdout: "a", stderr: "", cut: false });
    expect(headAndTail("abc".repeat(1000), 500).text).toMatch(/^abc[\s\S]*…[\s\S]*abc$/);
  });
});
