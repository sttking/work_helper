import { execFileSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import type { SshDomain, SshReachRow } from "@contracts/ssh";
import { fileIconName, fileIconUrl } from "@contracts/fileIcons";
import type { HostsAnswer } from "../src/core/hosts";
import { parseRect, parseStyle, scaleRect } from "../src/core/viewRect";
import { claimShell, CWD_PROBE, domainTarget, parseShells, remoteChild, resumeAt, wsHosts } from "../src/core/workspace";
import { say } from "../src/core/i18n";
import { formatSize, hostListNotes, hostMatches, modeString, octal, parentDir, parseOctalMode, shellQuote, tierLabel } from "../src/shared/wsFormat";
import { safeLocalName, Transfers, walkLocal } from "../src/main/workspace/transfers";
import type { RemoteFiles } from "../src/main/workspace/remoteFiles";
import type { WsTransfer } from "../src/shared/workspace";

// Purpose (ADR k5ws2e): 서버's work space — where its view sits over the console, how a host reads in its list, the probe
// that follows the terminal's directory without typing into it, the files pane's words, and the transfer queue's resume.

const cleanup: (() => void)[] = [];
afterEach(() => {
  for (const c of cleanup.splice(0)) c();
});

describe("the view's place in the main window", () => {
  it("takes the page's rectangle times its zoom, in whole pixels", () => {
    expect(scaleRect({ x: 188.4, y: 52, width: 1000.2, height: 700 }, 1.25, 0)).toEqual({ x: 236, y: 65, width: 1250, height: 875 });
    expect(scaleRect({ x: -5, y: 0, width: 10, height: 10 }, 1, 0)).toEqual({ x: 0, y: 0, width: 5, height: 10 });
  });

  it("refuses what is not a rectangle", () => {
    expect(parseRect({ x: 0, y: 0, width: 10, height: 10 })).toEqual({ x: 0, y: 0, width: 10, height: 10 });
    expect(parseRect({ x: 0, y: 0, width: 0, height: 10 })).toBeNull();
    expect(parseRect({ x: "0", y: 0, width: 10, height: 10 })).toBeNull();
    expect(parseRect({ x: 0, y: 0, width: 1e9, height: 10 })).toBeNull();
    expect(parseRect(null)).toBeNull();
  });
});

describe("a host as the list shows it", () => {
  const reach = (hosts: SshReachRow[]): HostsAnswer => ({ available: true, generatedAt: null, hosts });
  const box: SshReachRow = { host: "dev-box", address: "192.0.2.12", port: 22, user: "user1", route: "vpn", tier: 2 };
  const domain = (over: Partial<SshDomain>): SshDomain => ({
    name: "acme",
    auth: "key",
    target: { host: "deploy@192.0.2.30", port: 22, dir: "/opt/app" },
    jump: null,
    reach: { host: "acme", address: "192.0.2.30", port: 22, user: null, route: "customer_vpn" },
    ...over,
  });

  it("an internal box: its account and address, and its tier — none stated reads as Tier-1", () => {
    expect(wsHosts(reach([box]), [])).toEqual([{ host: "dev-box", kind: "internal", where: "user1@192.0.2.12:22", tier: 2, auth: null, unavailable: null }]);
    expect(wsHosts(reach([{ ...box, tier: undefined }]), [])[0]?.tier).toBe(1);
  });

  it("a customer row is the domain of that name the person may use, shown by its target setting", () => {
    const [h] = wsHosts(reach([{ host: "acme", address: "192.0.2.30", port: 22, user: null, route: "customer_vpn" }]), [
      domain({ jump: { host: "bastion.acme.example", port: 2222 } }),
    ]);
    expect(h).toEqual({ host: "acme", kind: "customer", where: "deploy@192.0.2.30 (경유 bastion.acme.example:2222)", tier: null, auth: "key", unavailable: null });
  });

  it("a customer row with no domain the person may use says so; a domain they do not reach is left out", () => {
    const hs = wsHosts(reach([{ host: "globex", address: "192.0.2.40", port: 22, user: null, route: "customer_vpn" }]), [domain({ name: "initech", reach: null })]);
    expect(hs).toHaveLength(1);
    expect(hs[0]).toMatchObject({ host: "globex", kind: "customer", where: "192.0.2.40" });
    expect(hs[0]!.unavailable).toBeTruthy();
  });

  it("a password customer domain opens only where the server says it can, and says why not", () => {
    expect(wsHosts(reach([]), [domain({ auth: "password", canConnect: false, unavailable: "계정이 없어요." })])[0]).toMatchObject({
      kind: "customer",
      auth: "password",
      unavailable: "계정이 없어요.",
    });
    // A server that runs no sessions for the 작업 공간 does not say `canConnect`: the domain is not opened.
    expect(wsHosts(reach([]), [domain({ auth: "password" })])[0]!.unavailable).toBeTruthy();
    expect(wsHosts(reach([]), [domain({ auth: "password", canConnect: true })])[0]!.unavailable).toBeNull();
  });

  it("the first row of a host stands for it, and an unreadable reach file lists the usable domains alone", () => {
    expect(wsHosts(reach([box, { ...box, address: "192.0.2.99" }]), []).map((h) => h.where)).toEqual(["user1@192.0.2.12:22"]);
    expect(wsHosts({ available: false }, [domain({})]).map((h) => h.host)).toEqual(["acme"]);
  });

  it("an unreadable reach file is said as that, never as no server open to the person", () => {
    const unread = say("workspace.reachUnreadable");
    expect(hostListNotes(true, 0, 0)).toEqual([unread]);
    expect(hostListNotes(true, 1, 1)).toEqual([unread]);
    expect(hostListNotes(true, 1, 0)).toEqual([unread, say("workspace.noMatch")]);
    expect(hostListNotes(false, 0, 0)).toEqual([say("workspace.noServers")]);
    expect(hostListNotes(false, 1, 0)).toEqual([say("workspace.noMatch")]);
    expect(hostListNotes(false, 1, 1)).toEqual([]);
  });

  it("pins a domain's target as a call of the same domain states it — the port only when it is not 22", () => {
    expect(domainTarget({ target: { host: "deploy@192.0.2.30", port: 22, dir: "/opt/app" }, jump: null })).toEqual({ host: "deploy@192.0.2.30", dir: "/opt/app", jumpHost: null });
    expect(domainTarget({ target: { host: "192.0.2.30", port: 2200, dir: "~/app" }, jump: { host: "bastion", port: 22 } })).toEqual({ host: "192.0.2.30:2200", dir: "~/app", jumpHost: "bastion" });
  });

  it("the filter matches name and address, every word", () => {
    expect(hostMatches({ host: "acme", where: "deploy@192.0.2.11" }, "acme 192.0")).toBe(true);
    expect(hostMatches({ host: "acme", where: "deploy@192.0.2.11" }, "globex")).toBe(false);
  });

  it("the status bar names a Tier-1 host by its step-up, without the reach file's word", () => {
    expect(tierLabel(1)).not.toContain("Tier-1");
    expect(tierLabel(2)).toBe("Tier-2");
    expect(tierLabel(null)).toBe("");
  });
});

describe("following the terminal's directory", () => {
  it("reads the shell's directory from its sibling process, never by typing into it", () => {
    expect(CWD_PROBE).toContain('--ppid "$PPID"');
    expect(CWD_PROBE).toContain("/proc/$p/cwd");
    expect(CWD_PROBE).not.toMatch(/PROMPT_COMMAND|PS1/);
  });

  it("reads one line per shell — its pid, its terminal and its directory — oldest first", () => {
    expect(parseShells("4120 /dev/pts/3 /home/user1/deploy/app/v3.0/\n4011 /dev/pts/1 /home/user1\n")).toEqual([
      { pid: 4011, tty: "/dev/pts/1", cwd: "/home/user1" },
      { pid: 4120, tty: "/dev/pts/3", cwd: "/home/user1/deploy/app/v3.0/" },
    ]);
    expect(parseShells("4011 /dev/pts/1 /srv/my dir\n")[0]!.cwd).toBe("/srv/my dir");
    expect(parseShells("")).toEqual([]);
    expect(parseShells("4011 /dev/pts/1 \nreadlink: no\n")).toEqual([]);
    expect(parseShells("4011 /dev/pts/1 /tmp/\u001b]0;x\n")).toEqual([]);
  });

  it("gives each pane the shell no other pane has, in the order the panes opened", () => {
    const seen = parseShells("10 /dev/pts/1 /a\n20 /dev/pts/2 /b\n30 /dev/pts/5 /c\n");
    expect(claimShell(seen, new Set(), 0)).toBe("/dev/pts/1");
    expect(claimShell(seen, new Set(["/dev/pts/1"]), 0)).toBe("/dev/pts/2");
    expect(claimShell(seen, new Set(["/dev/pts/1"]), 1)).toBe("/dev/pts/5");
    // A pane whose shell the probe does not show yet is not given another pane's.
    expect(claimShell(seen, new Set(["/dev/pts/1", "/dev/pts/2", "/dev/pts/5"]), 0)).toBeNull();
  });

  it("the probe runs in a plain sh and prints the lines it is read by", () => {
    const out = execFileSync("sh", ["-c", CWD_PROBE], { encoding: "utf8" });
    for (const line of out.split("\n").filter(Boolean)) expect(parseShells(line)).toHaveLength(1);
  });
});

describe("the files pane's words", () => {
  it("permission bits as ls shows them, and as the person types them", () => {
    expect(modeString(0o755, "dir")).toBe("drwxr-xr-x");
    expect(modeString(0o600, "file")).toBe("-rw-------");
    expect(modeString(0o4755, "file")).toBe("-rwsr-xr-x");
    expect(modeString(0o1777, "dir")).toBe("drwxrwxrwt");
    expect(parseOctalMode("755")).toBe(0o755);
    expect(parseOctalMode("2775")).toBe(0o2775);
    expect(parseOctalMode("rwx")).toBeNull();
    expect(parseOctalMode("888")).toBeNull();
    expect(octal(0o644)).toBe("644");
  });

  it("sizes, parents and a cd that survives any name", () => {
    expect(formatSize(512)).toBe("512 B");
    expect(formatSize(1.6 * 1024 ** 3)).toBe("1.6 GB");
    expect(parentDir("/home/user1/x")).toBe("/home/user1");
    expect(parentDir("/home")).toBe("/");
    expect(shellQuote("/opt/it's here")).toBe(`'/opt/it'\\''s here'`);
  });

  it("a remote name never walks out of its folder, here or on the PC", () => {
    expect(remoteChild("/opt", "a.txt")).toBe("/opt/a.txt");
    expect(() => remoteChild("/opt", "../etc")).toThrow();
    expect(() => remoteChild("/opt", "a/b")).toThrow();
    expect(safeLocalName("..")).toBe("_");
    expect(safeLocalName("a:b?.log")).toBe("a_b_.log");
    expect(safeLocalName("trailing. ")).toBe("trailing_");
  });
});

describe("the transfer queue", () => {
  it("goes on from what is at the destination when it is not longer than the source", () => {
    expect(resumeAt(100, null)).toBe(0);
    expect(resumeAt(100, 40)).toBe(40);
    expect(resumeAt(100, 100)).toBe(100);
    expect(resumeAt(100, 140)).toBe(0);
  });

  it("walks a dropped folder, and does not follow a link out of it", () => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), "quring-ws-"));
    cleanup.push(() => fs.rmSync(dir, { recursive: true, force: true }));
    fs.mkdirSync(path.join(dir, "patch", "sql"), { recursive: true });
    fs.writeFileSync(path.join(dir, "patch", "a.txt"), "aa");
    fs.writeFileSync(path.join(dir, "patch", "sql", "b.sql"), "bbb");
    try {
      fs.symlinkSync(os.homedir(), path.join(dir, "patch", "home"));
    } catch {
      /* no symlinks for this user (Windows) */
    }
    const w = walkLocal(path.join(dir, "patch"), "/opt/app");
    expect(w.dirs).toEqual(["/opt/app/patch", "/opt/app/patch/sql"]);
    expect(w.files.map((f) => [f.remote, f.size])).toEqual([
      ["/opt/app/patch/a.txt", 2],
      ["/opt/app/patch/sql/b.sql", 3],
    ]);
  });

  it("a failed upload resumes from the remote size; a closed tab's cannot", async () => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), "quring-ws-"));
    cleanup.push(() => fs.rmSync(dir, { recursive: true, force: true }));
    const local = path.join(dir, "pkg.tgz");
    fs.writeFileSync(local, Buffer.alloc(1000));
    const offsets: number[] = [];
    let fail = true;
    const files = {
      stat: async () => ({ kind: "file" as const, size: 400 }),
      put: async (_l: string, _r: string, offset: number, progress: (n: number) => void) => {
        offsets.push(offset);
        progress(offset + 400);
        if (fail) throw new Error("connection lost");
        progress(1000);
      },
    } as unknown as RemoteFiles;
    let list: WsTransfer[] = [];
    const changed: string[] = [];
    const q = new Transfers((l) => (list = l), (_sid, d) => changed.push(d));
    q.add({ conn: 1, host: "dev-box", dir: "up", remote: "/opt/app/pkg.tgz", local, size: 1000, files: async () => files });
    await new Promise((r) => setTimeout(r, 10));
    expect(list[0]).toMatchObject({ state: "failed", error: "connection lost", resumable: true });
    fail = false;
    q.resume(list[0]!.id);
    await new Promise((r) => setTimeout(r, 10));
    expect(offsets).toEqual([0, 400]);
    expect(list[0]).toMatchObject({ state: "done", done: 1000 });
    expect(changed).toEqual(["/opt/app"]);

    fail = true;
    q.add({ conn: 2, host: "dev-box", dir: "up", remote: "/opt/app/pkg.tgz", local, size: 1000, files: async () => files });
    await new Promise((r) => setTimeout(r, 10));
    q.dropSession(2);
    const second = list.find((t) => t.conn === 2)!;
    expect(second).toMatchObject({ resumable: false });
    q.resume(second.id);
    expect(list.find((t) => t.conn === 2)!.state).not.toBe("queued");
  });
});

describe("the console's theme in the work space", () => {
  it("takes the scheme and the known colour tokens, and drops anything that is not a colour", () => {
    expect(
      parseStyle({
        scheme: "dark",
        tokens: { "--fill-surface": "#282a36", "--text-danger": "oklch(78% .16 25)", "--fill-ground": "url(https://x/y)", "--evil": "#000", "--text-primary": "#fff; color: red" },
      }),
    ).toEqual({ scheme: "dark", tokens: { "--fill-surface": "#282a36", "--text-danger": "oklch(78% .16 25)" } });
    expect(parseStyle({ scheme: "sepia", tokens: {} })).toBeNull();
    expect(parseStyle(null)).toBeNull();
  });
});

describe("file icons — VS Code's Material Icon Theme", () => {
  it("picks by file name, then the longest extension, then the default", () => {
    expect(fileIconName("Dockerfile", "file")).toBe("docker");
    expect(fileIconName("index.d.ts", "file")).not.toBe(fileIconName("x.unknownext", "file"));
    expect(fileIconName("app.ts", "file")).toBe("typescript");
    expect(fileIconName("pkg.tar.gz", "file")).toBe("zip");
    expect(fileIconName("noext", "file")).toBe("file");
  });

  it("a folder by its name, open or closed", () => {
    expect(fileIconName("src", "dir")).toBe("folder-src");
    expect(fileIconName("src", "dir", true)).toBe("folder-src-open");
    expect(fileIconName("whatever", "dir")).toBe("folder");
  });

  it("is an SVG data URL — nothing of the name is in it", () => {
    const u = fileIconUrl("<script>.ts", "file");
    expect(u.startsWith("data:image/svg+xml;charset=utf-8,")).toBe(true);
    expect(u).not.toContain("script");
  });
});
