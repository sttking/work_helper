import { execFileSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, expect, it } from "vitest";
import { REMOTE_PUSH_MAX_BYTES } from "../contracts/src/remote";
import {
  commandInDir,
  describeRemote,
  dirWord,
  fileNameOf,
  isInside,
  isRemoteTool,
  parentOf,
  planRemote,
  remoteApprovalInput,
  sftpPath,
} from "../src/core/remoteTools";

// A conversation's 원격 서버 calls (ADR rd7pcn): the agent's command runs in the directory or not at all, nothing of the
// call is put into the line unquoted, and the file calls keep inside the directory as the host resolves it.

describe("the line remote_exec sends", () => {
  it("quotes an absolute directory, a single quote inside closed and escaped", () => {
    expect(dirWord("/srv/app")).toBe("'/srv/app'");
    expect(dirWord("/srv/it's here")).toBe(`'/srv/it'\\''s here'`);
    expect(dirWord("/a b/$(rm -rf ~)/`x`")).toBe("'/a b/$(rm -rf ~)/`x`'");
  });

  it("leaves the home's tilde unquoted so it expands, and quotes the rest", () => {
    expect(dirWord("~")).toBe("~");
    expect(dirWord("~/")).toBe("~");
    expect(dirWord("~/proj")).toBe("~/'proj'");
    expect(dirWord("~/it's")).toBe(`~/'it'\\''s'`);
  });

  it("puts the agent's command after a cd that ends the shell when it fails", () => {
    expect(commandInDir("/srv/app", "ls -la")).toBe("cd -- '/srv/app' || exit\nls -la");
    expect(commandInDir("~/proj", "git status")).toBe("cd -- ~/'proj' || exit\ngit status");
  });

  it("refuses a directory that is not absolute or under ~", () => {
    for (const d of ["", " ", "proj", "./x", "~root", "~root/x", "/a\nb", "/a\u0000b"]) {
      expect(() => commandInDir(d, "ls"), JSON.stringify(d)).toThrow();
    }
  });

  const posixShell = process.platform !== "win32" && fs.existsSync("/bin/sh");
  it.runIf(posixShell)("★ in a real shell: runs in the directory, expands ~, and runs nothing after a failed cd", () => {
    const home = fs.mkdtempSync(path.join(os.tmpdir(), "quring-home-"));
    const quoted = path.join(home, "it's a dir");
    fs.mkdirSync(quoted);
    fs.mkdirSync(path.join(home, "proj"));
    const run = (line: string) => {
      try {
        return { code: 0, out: execFileSync("/bin/sh", ["-c", line], { env: { HOME: home, PATH: process.env["PATH"] ?? "" }, encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }) };
      } catch (e) {
        const x = e as { status: number; stdout: string };
        return { code: x.status, out: x.stdout };
      }
    };
    expect(run(commandInDir(quoted, "pwd")).out.trim()).toBe(fs.realpathSync(quoted));
    expect(run(commandInDir("~/proj", "pwd")).out.trim()).toBe(fs.realpathSync(path.join(home, "proj")));
    expect(run(commandInDir("~", "pwd")).out.trim()).toBe(fs.realpathSync(home));
    // A command with `;` and a second line: nothing of it runs when the directory is missing, and the status is cd's.
    const marker = path.join(home, "ran");
    const r = run(commandInDir(path.join(home, "missing"), `echo one; touch '${marker}'\ntouch '${marker}'`));
    expect(r.code).not.toBe(0);
    expect(r.out).toBe("");
    expect(fs.existsSync(marker)).toBe(false);
    // The directory's own quote cannot end the word.
    const evil = path.join(home, "x'; touch '" + marker + "'; '");
    expect(run(commandInDir(evil, "true")).code).not.toBe(0);
    expect(fs.existsSync(marker)).toBe(false);
    fs.rmSync(home, { recursive: true, force: true });
  });
});

describe("planning a call", () => {
  it("knows the three tools only", () => {
    expect(isRemoteTool("remote_exec")).toBe(true);
    expect(isRemoteTool("remote_pull")).toBe(true);
    expect(isRemoteTool("remote_push")).toBe(true);
    expect(isRemoteTool("ssh_exec")).toBe(false);
    expect(isRemoteTool(undefined)).toBe(false);
  });

  it("keeps the agent's command as it came and builds the line from it", () => {
    const p = planRemote("remote_exec", { alias: "web", dir: "/srv/app", command: "grep -r 'x' ." });
    expect(p).toEqual({ tool: "remote_exec", alias: "web", dir: "/srv/app", command: "grep -r 'x' .", line: "cd -- '/srv/app' || exit\ngrep -r 'x' .", secrets: [] });
    expect(describeRemote(p)).toBe("grep -r 'x' .");
  });

  it("refuses an empty command, a NUL, a missing directory, a bad path or size", () => {
    expect(() => planRemote("remote_exec", { dir: "/a", command: " " })).toThrow();
    expect(() => planRemote("remote_exec", { dir: "/a", command: "ls\u0000" })).toThrow();
    expect(() => planRemote("remote_exec", { command: "ls" })).toThrow();
    expect(() => planRemote("remote_pull", { dir: "/a", path: "rel/x" })).toThrow();
    expect(() => planRemote("remote_push", { dir: "/a", path: "/a/x", size: -1 })).toThrow();
    expect(() => planRemote("remote_push", { dir: "/a", path: "/a/x", size: 1.5 })).toThrow();
    expect(() => planRemote("remote_push", { dir: "/a", path: "/a/x", size: REMOTE_PUSH_MAX_BYTES + 1 })).toThrow();
    expect(() => planRemote("remote_push", { dir: "/a", path: "/a/", size: 1 })).toThrow();
    expect(() => planRemote("remote_push", { dir: "/a", path: "/a/..", size: 1 })).toThrow();
    expect(() => planRemote("fleet_exec", { dir: "/a", command: "ls" })).toThrow();
  });

  it("takes a push at the bound and an alias that is absent as empty", () => {
    expect(planRemote("remote_push", { dir: "~/a", path: "~/a/f.txt", size: REMOTE_PUSH_MAX_BYTES })).toEqual({
      tool: "remote_push", alias: "", dir: "~/a", path: "~/a/f.txt", size: REMOTE_PUSH_MAX_BYTES,
    });
  });
});

describe("the path rule of the file calls", () => {
  it("asks SFTP for the home as its starting directory", () => {
    expect(sftpPath("~")).toBe(".");
    expect(sftpPath("~/")).toBe(".");
    expect(sftpPath("~/a/b")).toBe("a/b");
    expect(sftpPath("/abs/x")).toBe("/abs/x");
  });

  it("★ is the directory or inside it — never a sibling sharing its prefix, never relative", () => {
    expect(isInside("/srv/app", "/srv/app")).toBe(true);
    expect(isInside("/srv/app", "/srv/app/")).toBe(true);
    expect(isInside("/srv/app", "/srv/app/a/b")).toBe(true);
    expect(isInside("/srv/app/", "/srv/app/a")).toBe(true);
    expect(isInside("/srv/app", "/srv/app2/x")).toBe(false);
    expect(isInside("/srv/app", "/srv")).toBe(false);
    expect(isInside("/srv/app", "/srv/app/../other")).toBe(false);
    expect(isInside("/srv/app", "/etc/passwd")).toBe(false);
    expect(isInside("/srv/app", "srv/app/x")).toBe(false);
    expect(isInside("srv/app", "/srv/app/x")).toBe(false);
    expect(isInside("/", "/anything")).toBe(true);
  });

  it("writes a plain file name into its parent", () => {
    expect(fileNameOf("/a/b.txt")).toBe("b.txt");
    expect(fileNameOf("~/b.txt")).toBe("b.txt");
    expect(() => fileNameOf("~")).toThrow();
    expect(() => fileNameOf("/a/")).toThrow();
    expect(parentOf("/a/b.txt")).toBe("/a");
    expect(parentOf("~/b.txt")).toBe("~");
    expect(parentOf("~/d/b.txt")).toBe("~/d");
  });
});

describe("the approval window for a remote server call", () => {
  const where = { server: "acme-app", account: "agent-me", conversation: "배포 점검", expiresAt: "2026-11-08T10:00:00Z", terminal: false };

  it("shows the agent's command, not the cd, and the directory as a row", () => {
    const a = remoteApprovalInput(planRemote("remote_exec", { alias: "app", dir: "/srv/app", command: "rm -f old.log" }), where);
    expect(a.body?.text).toBe("rm -f old.log");
    expect(a.body?.text).not.toContain("cd --");
    expect(a.rows.map(([k]) => k)).toEqual(["별칭", "서버", "디렉터리", "계정", "대화", "만료"]);
    expect(Object.fromEntries(a.rows)).toMatchObject({ 별칭: "app", 서버: "acme-app", 디렉터리: "/srv/app", 계정: "agent-me", 대화: "배포 점검" });
    expect(a.accept).toBe("실행");
    expect(a.terminal).toBe(false);
  });

  it("shows the path of a pull, and the path and size of a push", () => {
    const pull = remoteApprovalInput(planRemote("remote_pull", { alias: "n", dir: "/srv", path: "/srv/a.log" }), where);
    expect(pull.body?.text).toBe("/srv/a.log");
    const push = remoteApprovalInput(planRemote("remote_push", { alias: "n", dir: "/srv", path: "/srv/a.txt", size: 12 }), where);
    expect(push.body?.text).toBe("/srv/a.txt");
    expect(Object.fromEntries(push.rows)["크기"]).toBe("12 bytes");
    expect(push.accept).toBe("쓰기");
  });

  it("makes hidden characters visible in the command and says so", () => {
    const a = remoteApprovalInput(planRemote("remote_exec", { alias: "n", dir: "/srv", command: "echo ‮abc" }), where);
    expect(a.body?.hadHidden).toBe(true);
    expect(a.body?.text).not.toContain("‮");
  });
});
