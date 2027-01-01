// boundary — a command on this PC does not reach what the person blocked: the places are closed before it starts, it is started
// marked, and what Windows cannot keep it from is asked about however the person is asked otherwise.
//
// Rule: PCU-I12, PCU-C7
import { existsSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { aroundBlocks } from "../src/core/aroundBlocks";
import type { Place } from "../src/core/pcPlaces";
import { CommandKeep, type KeepPrograms, type LooseWhy } from "../src/main/pcUse/commandKeep";

let dir: string;
beforeEach(() => void (dir = mkdtempSync(join(tmpdir(), "keep-"))));
afterEach(() => rmSync(dir, { recursive: true, force: true }));

const BLOCKED = { path: "D:\\일\\급여", id: "a:1" };

function setup(o: { blocked?: Place[]; why?: Record<string, LooseWhy | "gone">; fails?: boolean; real?: Record<string, string>; reach?: string | null } = {}) {
  let list = o.blocked ?? [BLOCKED];
  let now = 0;
  const closed = new Set<string>();
  const close = vi.fn(async (places: readonly Place[]) => {
    if (o.fails) throw new Error("no");
    return places.map((p) => {
      const was = closed.has(p.path) ? null : `was ${p.path}`;
      closed.add(p.path);
      return { path: p.path, why: o.why?.[p.path] ?? null, was };
    });
  });
  const open = vi.fn(async (p: Place, _was: string | null, _keep: readonly string[]) => void closed.delete(p.path));
  const programs: KeepPrograms = { close, open, reach: async () => o.reach ?? null, through: "hold.exe" };
  const make = (has: KeepPrograms | null = programs): CommandKeep =>
    new CommandKeep({
      programs: has,
      blocked: () => list,
      needed: async () => ["C:\\Users\\kim", "C:\\Users\\kim\\AppData\\Local", "C:\\Windows"],
      real: async (p) => o.real?.[p] ?? p,
      file: join(dir, "pc-closed.json"),
      now: () => now,
    });
  return { keep: make(), make, close, open, closed, block: (l: Place[]) => (list = l), later: (ms: number) => (now += ms) };
}

describe("before a command", () => {
  it("★ every blocked place is closed, and the command is started marked", async () => {
    const s = setup();
    expect(await s.keep.ready(true)).toEqual({ blocked: [BLOCKED.path], loose: [], through: "hold.exe" });
    expect(s.close).toHaveBeenCalledWith([BLOCKED]);
    // One started with nothing blocked is kept out of what is blocked while it runs.
    expect(await setup({ blocked: [] }).keep.ready(true)).toMatchObject({ blocked: [], through: "hold.exe" });
  });

  it("★ is looked at again for the next one, for what was put there since, and for a place blocked just now", async () => {
    const s = setup();
    await s.keep.ready(true);
    await s.keep.ready(true);
    expect(s.close).toHaveBeenCalledTimes(1);
    s.later(10_000);
    await s.keep.ready(true);
    expect(s.close).toHaveBeenCalledTimes(2);
    s.block([BLOCKED, { path: "D:\\b" }]);
    expect((await s.keep.ready(true)).blocked).toHaveLength(2);
    expect(s.close).toHaveBeenCalledTimes(3);
  });

  it("★ what cannot be closed is told, and one that is gone is not", async () => {
    const [net, gone] = [{ path: "\\\\files\\hr" }, { path: "D:\\gone" }];
    const s = setup({ blocked: [BLOCKED, net, gone], why: { [net.path]: "network", [gone.path]: "gone" } });
    expect((await s.keep.ready(true)).loose).toEqual([{ path: net.path, why: "network" }]);
    expect((await setup({ fails: true }).keep.ready(true)).loose).toEqual([{ path: BLOCKED.path, why: "unknown" }]);
  });

  it("★ a place that the system or programs live in keeps its permissions, and is told as open", async () => {
    for (const path of ["C:\\", "c:\\users", "C:\\Users\\kim", "C:\\Users\\kim\\AppData", "C:\\Windows"]) {
      const s = setup({ blocked: [{ path }] });
      expect((await s.keep.ready(true)).loose).toEqual([{ path, why: "wide" }]);
      expect(s.close).not.toHaveBeenCalled();
    }
    expect((await setup({ blocked: [{ path: "C:\\Users\\kim\\Documents" }] }).keep.ready(true)).loose).toEqual([]);
  });

  it("★ where the deployment wants none of it, commands run as they are and what was closed is opened again", async () => {
    const s = setup();
    await s.keep.ready(true);
    expect(await s.keep.ready(false)).toEqual({ blocked: [], loose: [], through: null });
    expect(s.open).toHaveBeenCalledWith({ path: BLOCKED.path }, `was ${BLOCKED.path}`, []);
    expect(s.closed.size).toBe(0);
    await s.keep.ready(false);
    expect(s.open).toHaveBeenCalledTimes(1);
    await s.keep.ready(true);
    expect(s.closed.size).toBe(1);
  });

  it("★ of two places opened again, one in the other, neither takes the other's turn", async () => {
    const inner = { path: `${BLOCKED.path}\\안쪽` };
    const s = setup({ blocked: [BLOCKED, inner] });
    await s.keep.ready(true);
    await s.keep.ready(false);
    expect(s.open.mock.calls).toEqual([
      [{ path: BLOCKED.path }, `was ${BLOCKED.path}`, [inner.path]],
      [{ path: inner.path }, `was ${inner.path}`, []],
    ]);
  });

  it("★ a place blocked just now is closed at once only when the deployment's last word is that it wants it", async () => {
    const s = setup();
    // Started just now, no call has said it yet.
    await s.keep.blockedNow();
    expect(s.close).not.toHaveBeenCalled();
    await s.keep.ready(true);
    const more = { path: "D:\\b" };
    s.block([BLOCKED, more]);
    await s.keep.blockedNow();
    expect(s.closed.has(more.path)).toBe(true);
    // A file that is fetched carries the word too.
    await s.keep.check("D:\\a.txt", "7", false);
    await s.keep.blockedNow();
    expect(s.closed.size).toBe(0);
  });

  it("does nothing on a system without it", async () => {
    expect(await setup().make(null).ready(true)).toEqual({ blocked: [], loose: [], through: null });
  });
});

describe("a place that is unblocked", () => {
  it("★ gets back the permissions it had first, also after the app was started again", async () => {
    const s = setup();
    await s.keep.ready(true);
    // Something opened it meanwhile: how it was the first time counts.
    s.closed.clear();
    s.later(10_000);
    await s.keep.ready(true);
    s.block([{ path: "D:\\일\\급여\\안쪽" }]);
    await s.make().unblocked(BLOCKED);
    expect(s.open).toHaveBeenCalledWith(BLOCKED, `was ${BLOCKED.path}`, ["D:\\일\\급여\\안쪽"]);
    expect(readFileSync(join(dir, "pc-closed.json"), "utf8")).toBe("[]");
  });

  it("is opened though nothing is remembered of it", async () => {
    const s = setup({ blocked: [] });
    await s.keep.unblocked(BLOCKED);
    expect(s.open).toHaveBeenCalledWith(BLOCKED, null, []);
    expect(existsSync(join(dir, "pc-closed.json"))).toBe(true);
  });
});

describe("a path", () => {
  it("★ leads into a blocked place by its real place too, and by no more than whole names", async () => {
    const { keep } = setup({ real: { "D:\\j\\a.xlsx": "D:\\일\\급여\\a.xlsx" } });
    for (const p of [BLOCKED.path, "d:/일/급여/a.xlsx", "D:\\일\\x\\..\\급여\\a", "D:\\j\\a.xlsx"]) expect(await keep.holds(p)).toBe(true);
    for (const p of ["D:\\일", "D:\\일\\급여2\\a", "C:\\일\\급여"]) expect(await keep.holds(p)).toBe(false);
  });

  it("★ is brought back only when a command would open the very file", async () => {
    await expect(setup({ reach: "7" }).keep.check("D:\\a.txt", "7", true)).resolves.toBeUndefined();
    await expect(setup({ reach: "8" }).keep.check("D:\\a.txt", "7", true)).rejects.toThrow();
    // A second name of a file in a blocked place.
    await expect(setup({ reach: null }).keep.check("D:\\a.txt", "7", true)).rejects.toThrow();
    await expect(setup({ reach: "7" }).keep.check(`${BLOCKED.path}\\a`, "7", true)).rejects.toThrow();
    await expect(setup({ reach: null }).keep.check(`${BLOCKED.path}\\a`, "7", false)).resolves.toBeUndefined();
  });
});

describe("a way Windows does not keep", () => {
  const ways = (s: string): string[] => aroundBlocks(s, ["MYPC", "192.168.0.7"], [BLOCKED.path]).map((r) => r.part);

  it("★ is seen in a script", () => {
    for (const s of [
      "schtasks /create /tn x /tr y", "Register-ScheduledTask -TaskName x", "cmd /c 'schtasks /run /tn x'", "(New-Object -ComObject Schedule.Service)",
      "$s = New-Object -ComObject Shell.Application", "New-Object -Com Excel.Application", "explorer.exe D:\\", "[Runtime.InteropServices.Marshal]::GetActiveObject('Excel.Application')",
      "type \\\\localhost\\d$\\a", "Get-Content //127.0.0.1/share/a", "dir \\\\mypc\\share", "dir \\\\MYPC.corp.example\\share", "dir \\\\192.168.0.7\\x\\", "dir \\\\other\\D$",
      "type \\\\?\\UNC\\localhost\\c$\\a", "type \\\\.\\UNC\\127.0.0.1\\share\\a", "type //?/unc/localhost/share/a", "dir \\\\?\\UNC\\mypc\\share\\", "dir \\\\?\\UNC\\other\\D$",
      "Start-Process x -Verb RunAs", "runas /user:a cmd", "Invoke-Command -ComputerName x {}", "wsl cat /mnt/d/a", "docker run -v D:\\:/d alpine", "ssh me@localhost type a",
      "sc.exe create x binPath= y", "New-ItemProperty HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Run -Name x", `ii '${BLOCKED.path}\\a.xlsx'`,
    ]) expect(ways(s), s).not.toEqual([]);
  });

  it("is not seen in what people run every day", () => {
    for (const s of [
      "git status; git commit -m 'x'", "npm install", "npm run start", "curl.exe http://localhost:3000/a", "Invoke-WebRequest http://localhost/a", "Invoke-RestMethod https://192.168.0.7/x/", "python a.py",
      "Get-ChildItem D:\\일 | ConvertTo-Json -Compress", "New-Object -ComObject Scripting.Dictionary", "docker ps", "Start-Process notepad", "Get-Content \\\\files\\team\\a.txt", "Get-Content \\\\?\\UNC\\files\\team\\a.txt", "Get-Content \\\\?\\D:\\a.txt", "Compress-Archive a b",
    ]) expect(ways(s), s).toEqual([]);
  });
});
