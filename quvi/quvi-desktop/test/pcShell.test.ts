import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { judgeBash } from "../src/core/bashRules";
import type { UseGrant } from "../src/core/pcUse";
import { askedOf } from "../src/core/pcUseWords";
import type { Kept } from "../src/main/pcUse/commandKeep";
import { readParts, Shell, type ShellHost } from "../src/main/pcUse/shell";
import { UseAsk } from "../src/main/pcUse/useAsk";
import { UseGrants } from "../src/main/pcUse/useGrants";
import type { PendingCall, RelayResult } from "../src/main/relay/callKinds";
import { pcShellCalls } from "../src/main/relay/pcShellCalls";
import type { PcUseGrantInput } from "../src/shared/local";

// invariant: a command runs on this PC only by a grant of the command line, asked about once in the app's window with how it is asked
// from then on. Risky ones are asked about each time unless the person chose otherwise, and a deployment can hold that. A command goes on
// after its answer, and stops with what it started when it is told to, or when its grant ends; then its output is not given either.
// Rule: PCU-I1, PCU-I5, PCU-I6, PCU-I7, PCU-I12

const about = { server: "https://chat.example.com", model: "m", viewers: [] };
const policy = {
  blocked: [], heldOnly: false, maxBytes: null as number | null, grant: { scope: "conversation", subfolders: true, standingAllowed: true, standingDays: null }, change: { readingOnly: false },
  look: { words: [], labels: [], forms: [], unreadable: "ask" },
};
const pwsh = process.env["QUVI_TEST_PWSH"];

let n = 0;
let home: string;
let host: ShellHost;
let shell: Shell;
let grants: UseGrants;
let asked: PcUseGrantInput[];
let answer: unknown;
let goingOn: string[];
let ran: string[];
let sent: Buffer[];
let waits: boolean;
let kept: Kept;
let within: string | null;
let closes: boolean[];

beforeEach(() => {
  home = realpathSync(mkdtempSync(join(tmpdir(), "pc-shell-")));
  host = { name: "bash", program: "/bin/bash", env: process.env, home };
  shell = new Shell(async () => host);
  [asked, goingOn, ran, sent] = [[], [], [], []];
  waits = true;
  kept = { blocked: [], loose: [], through: null };
  within = null;
  closes = [];
  answer = { picked: [null], scope: "conversation", ask: "risky" };
  grants = new UseGrants({ file: join(home, "g.json"), who: () => "s ada", ended: (g) => shell.stop(g.id) });
});
afterEach(() => shell.stop());

const handler = () => {
  const ask = new UseAsk({
    grants,
    blocks: true,
    open: (input) => {
      asked.push(input);
      return { result: Promise.resolve(answer), close: () => undefined } as never;
    },
    granted: () => undefined,
    waits: async () => waits,
  });
  return pcShellCalls({
    shell: "bash",
    at: "pc-at-0123456789ab",
    waits: async () => waits,
    keep: {
      ready: async (on) => (closes.push(on), kept),
      holds: async (at) => within !== null && at.startsWith(within),
      check: async (at) => {
        if (within !== null && at.startsWith(within)) throw new Error("closed");
      },
    },
    pcNames: () => [],
    where: async () => host,
    // Not where the test is: a line run in /tmp is asked about for that.
    risks: async (_h, script) => judgeBash(script, "/Users/me", "/Users/me").reasons,
    grant: async (c, a) => (await ask.ask(c, [{ thing: "shell", names: null, name: null }], a))[0]!,
    holds: (id) => grants.one(id),
    stopAsking: (id) => grants.askBy(id, "never"),
    start: (p) => shell.start(p),
    job: (id, conversation) => shell.job(id, conversation),
    goesOn: (job) => goingOn.push(job.id),
    record: (l) => ran.push(`${l.act} ${l.path}`),
    retryMs: 1,
  });
};

const call = (tool: string, args: object, conversation = "c1"): PendingCall =>
  ({ id: `call-${++n}`, server: "pc", domain: "", tool, args, conversation: { id: conversation, title: "정리" }, expiresAt: new Date(Date.now() + 60_000).toISOString(), auto: true }) as unknown as PendingCall;
const runCall = (script: string, over: object = {}, conversation = "c1") =>
  call("pc_shell_run", { script, shell: "bash", why: "보려고", waitSeconds: 10, about, policy, asks: { ask: "risky", held: false }, ...over }, conversation);
const ctx = (over: object = {}) => ({
  asked: false, option: false, cancelled: false, onCancel: () => undefined,
  api: { fetch: async (_p: string, o: { body: Uint8Array }) => (sent.push(Buffer.from(o.body)), new Response(JSON.stringify({ next: Buffer.concat(sent).length }), { status: 200 })) },
  ...over,
}) as never;

type Handler = ReturnType<typeof handler>;
async function go(h: Handler, c: PendingCall, over: object = {}) {
  const p = await h.prepare(c);
  return { p, said: JSON.parse(((await h.run(c, p, ctx(over))) as RelayResult).stdout!) as Record<string, unknown> };
}
const alive = (pid: number): boolean => {
  try {
    // One killed and not yet collected by its parent is over.
    return !/^State:\s+Z/m.test(readFileSync(`/proc/${pid}/status`, "utf8"));
  } catch {
    return false;
  }
};

describe.skipIf(process.platform === "win32")("a command", () => {
  it("★ is run in the person's home, and tells its outputs and its end apart", async () => {
    const h = handler();
    const { p, said } = await go(h, runCall("pwd; echo oops >&2; exit 3"));
    expect(said).toMatchObject({ running: false, exitCode: 3, stdout: `${home}\n`, stderr: "oops\n", cut: false });
    expect(p.asks).toEqual([]);
    expect(p.ranBy?.()).toEqual([grants.all()[0]!.id]);
    expect(ran).toEqual(["ran pwd; echo oops >&2; exit 3"]);
  });

  it("★ is asked about once for the grant, which is told with how it is asked", async () => {
    answer = { picked: [null], scope: "standing", ask: "always" };
    const h = handler();
    await go(h, runCall("true"));
    await go(h, runCall("true"), { asked: true });
    expect(asked).toHaveLength(1);
    expect(asked[0]).toMatchObject({ things: [{ thing: "shell", names: [] }], asks: { first: "risky", ways: ["risky", "never", "always"] } });
    expect(grants.all()[0]).toMatchObject({ thing: "shell", ask: "always", conversation: null });
    expect(askedOf(grants.all()[0]!)).toHaveLength(1);
    expect((await h.prepare(runCall("true"))).asks).toHaveLength(1);
  });

  it("★ runs nothing when the person gives no grant", async () => {
    answer = null;
    await expect(handler().prepare(runCall("touch x"))).rejects.toThrow();
    expect(existsSync(join(home, "x"))).toBe(false);
  });

  it("★ is asked about when it is risky, until the person says not to", async () => {
    const h = handler();
    const [one, two] = [runCall("rm -f a"), runCall("rm -f b")];
    const [p, waiting] = [await h.prepare(one), await h.prepare(two)];
    expect(p.asks!.map((r) => r.part)).toEqual(["rm"]);
    expect(p.approval).toMatchObject({ body: { text: "rm -f a" } });
    expect(p.approval.option).toBeDefined();
    expect(await waiting.asksNow!()).toHaveLength(1);
    await h.run(one, p, ctx({ asked: true, option: true }));
    expect(await waiting.asksNow!()).toEqual([]);
    expect((await h.prepare(runCall("rm -f c"))).asks).toEqual([]);
  });

  it("★ is asked about however the person chose, where the deployment holds it", async () => {
    answer = { picked: [null], scope: "conversation", ask: "never" };
    const h = handler();
    const held = { asks: { ask: "risky", held: true } };
    const p = await h.prepare(runCall("rm -f a", held));
    expect(asked[0]!.asks!.ways).not.toContain("never");
    expect(p.asks).toHaveLength(1);
    expect(p.approval.option).toBeUndefined();
    grants.askBy(grants.all()[0]!.id, "never");
    expect((await h.prepare(runCall("rm -f a", held))).asks).toHaveLength(1);
  });

  it("★ is asked about when it starts in a place of keys or passwords", async () => {
    const h = handler();
    expect((await h.prepare(runCall("cat config", { dir: "~/.aws" }))).asks).toHaveLength(1);
    expect((await h.prepare(runCall("cat config", { dir: "~/work" }))).asks).toEqual([]);
  });

  it("★ goes on after its answer, is looked at and stopped, with what it started", async () => {
    const h = handler();
    const c = runCall("echo $$; sleep 60 & echo $!; wait", { waitSeconds: 0.5 });
    const { said } = await go(h, c);
    expect(said).toMatchObject({ running: true, exitCode: null });
    expect(goingOn).toEqual([c.id]);
    const pids = String(said["stdout"]).trim().split("\n").map(Number);
    expect(pids.every(alive)).toBe(true);
    await expect(go(h, call("pc_shell_look", { job: c.id, waitSeconds: 0 }, "c2"))).rejects.toThrow();
    expect((await go(h, call("pc_shell_look", { job: c.id, waitSeconds: 0 }))).said).toMatchObject({ running: true });
    expect((await go(h, call("pc_shell_stop", { job: c.id }))).said).toMatchObject({ running: false, stopped: true });
    await vi.waitFor(() => expect(pids.some(alive)).toBe(false));
  });

  it("★ stops when its grant ends, and its output is not given", async () => {
    const h = handler();
    const c = runCall("echo secret; sleep 60");
    const p = await h.prepare(c);
    const running = h.run(c, p, ctx());
    setTimeout(() => grants.withdraw(grants.all()[0]!.id), 200);
    await expect(running).rejects.toThrow();
    expect(shell.job(c.id, "c1")).toMatchObject({ stopped: true });
    await expect(go(h, call("pc_shell_look", { job: c.id, waitSeconds: 0 }))).rejects.toThrow();
  });

  it("★ is not run when it was withdrawn or stopped while it waited to be asked about", async () => {
    const h = handler();
    const c = runCall("rm -f a; touch ran");
    const p = await h.prepare(c);
    await go(h, call("pc_shell_stop", { job: c.id }));
    await expect(h.run(c, p, ctx({ asked: true }))).rejects.toThrow();
    const d = runCall("rm -f a; touch ran");
    const q = await h.prepare(d);
    grants.withdraw(grants.all()[0]!.id);
    await expect(Promise.resolve(q.asksNow!())).rejects.toThrow();
    await expect(h.run(d, q, ctx({ asked: true }))).rejects.toThrow();
    expect(existsSync(join(home, "ran"))).toBe(false);
  });

  it("★ puts up no window for a call whose turn was stopped while it stood in a line", async () => {
    const h = handler();
    const p = await h.prepare(runCall("rm -f a"));
    waits = false;
    await expect(Promise.resolve(p.asksNow!())).rejects.toThrow();
    grants.withdraw(grants.all()[0]!.id);
    await expect(h.prepare(runCall("true"))).rejects.toThrow();
    expect(asked).toHaveLength(1);
    expect(grants.all()).toEqual([]);
  });

  it("★ is stopped by a word that comes while it is being started", async () => {
    const h = handler();
    const c = runCall("sleep 60");
    const p = await h.prepare(c);
    const running = h.run(c, p, ctx());
    await go(h, call("pc_shell_stop", { job: c.id }));
    expect(JSON.parse(((await running) as RelayResult).stdout!)).toMatchObject({ running: false, stopped: true });
  });

  it("★ is stopped with what it started before the app ends, and none is started after", async () => {
    const h = handler();
    const { said } = await go(h, runCall("echo $$; sleep 60 & echo $!; wait", { waitSeconds: 0.5 }));
    const pids = String(said["stdout"]).trim().split("\n").map(Number);
    expect(pids.every(alive)).toBe(true);
    await shell.end();
    expect(pids.some(alive)).toBe(false);
    expect(shell.end()).toBeNull();
    await expect(go(h, runCall("touch ran"))).rejects.toThrow();
    expect(existsSync(join(home, "ran"))).toBe(false);
  });

  it("★ is killed before the app ends when it does not listen to being stopped", async () => {
    const { said } = await go(handler(), runCall("(trap '' TERM; echo $BASHPID; while :; do sleep 1; done) & wait", { waitSeconds: 0.5 }));
    const pid = Number(String(said["stdout"]).trim());
    expect(alive(pid)).toBe(true);
    shell.stop();
    await shell.end();
    await vi.waitFor(() => expect(alive(pid)).toBe(false));
  }, 15_000);

  it("ends though a program it left running holds its output", async () => {
    const started = Date.now();
    const { said } = await go(handler(), runCall("sleep 30 & echo done"));
    expect(said).toMatchObject({ running: false, exitCode: 0, stdout: "done\n" });
    expect(Date.now() - started).toBeLessThan(5_000);
  });

  it("says when the PC has another shell, or no such folder", async () => {
    await expect(handler().prepare(runCall("ls", { shell: "powershell" }))).rejects.toThrow("bash");
    await expect(go(handler(), runCall("ls", { dir: "~/nowhere" }))).rejects.toThrow("nowhere");
  });

  it("says when the shell does not start", async () => {
    host = { ...host, program: join(home, "none") };
    expect((await go(handler(), runCall("ls"))).said).toMatchObject({ running: false, exitCode: null, error: expect.stringContaining("ENOENT") });
  });
});

describe.skipIf(process.platform === "win32")("a command beside what the person blocked", () => {
  const LOOSE: Kept = { blocked: ["Z:\\hr"], loose: [{ path: "Z:\\hr", why: "network" }], through: null };

  it("★ is started through what marks it, with the shell's own arguments", async () => {
    const through = join(home, "through");
    writeFileSync(through, '#!/bin/sh\necho "$1"; shift; exec "$@"\n', { mode: 0o755 });
    kept = { blocked: ["D:\\hr"], loose: [], through };
    const { p, said } = await go(handler(), runCall("echo 'a  b'; exit 4"));
    expect(p.asks).toEqual([]);
    expect(said).toMatchObject({ exitCode: 4, stdout: "shell\na  b\n" });
  });

  it("★ is asked about when a blocked place is not closed or it takes a way round, though the person chose not to be asked", async () => {
    answer = { picked: [null], scope: "conversation", ask: "never" };
    const h = handler();
    kept = LOOSE;
    const p = await h.prepare(runCall("true"));
    expect(p.asks).toHaveLength(1);
    expect(await p.asksNow!()).toHaveLength(1);
    expect(p.approval.option).toBeUndefined();
    kept = { ...LOOSE, loose: [] };
    expect((await h.prepare(runCall("true"))).asks).toEqual([]);
    expect((await h.prepare(runCall("schtasks /run /tn x"))).asks).toHaveLength(1);
    kept = { blocked: [], loose: [], through: null };
    expect((await h.prepare(runCall("schtasks /run /tn x"))).asks).toEqual([]);
  });

  it("★ does not run when a place came open after it was asked about", async () => {
    const h = handler();
    const c = runCall("touch ran");
    kept = { ...LOOSE, loose: [] };
    const p = await h.prepare(c);
    kept = LOOSE;
    await expect(h.run(c, p, ctx())).rejects.toThrow();
    expect(existsSync(join(home, "ran"))).toBe(false);
  });

  it("★ neither starts in a blocked place nor brings a file from one", async () => {
    kept = { ...LOOSE, loose: [] };
    within = join(home, "hr");
    const h = handler();
    await expect(h.prepare(runCall("ls", { dir: "~/hr" }))).rejects.toThrow();
    mkdirSync(within);
    writeFileSync(join(within, "a"), "1");
    await expect(go(h, call("pc_shell_fetch", { why: "x", about, policy, asks: { ask: "risky", held: false }, path: "~/hr/a" }))).rejects.toThrow("closed");
    expect(sent).toEqual([]);
  });

  it("★ is kept out unless the deployment says no, and the person is told which", async () => {
    const h = handler();
    await go(h, runCall("true"));
    expect(closes.every((on) => on)).toBe(true);
    expect(asked[0]!.keepsBlocked).toBe(true);
    closes = [];
    grants.withdraw(grants.all()[0]!.id);
    await go(h, runCall("true", { asks: { ask: "risky", held: false, blocked: false } }));
    expect(closes.some((on) => on)).toBe(false);
    expect(asked[1]!.keepsBlocked).toBe(false);
  });
});

describe.skipIf(process.platform === "win32")("what is brought back", () => {
  const fetchCall = (what: object, over: object = {}) => call("pc_shell_fetch", { why: "x", about, policy: { ...policy, ...over }, asks: { ask: "risky", held: false }, ...what });

  it("★ is the file, whole, and the output an answer had to cut", async () => {
    const h = handler();
    const c = runCall("seq 1 20000; printf made > out.bin");
    expect((await go(h, c)).said).toMatchObject({ cut: true });
    expect((await go(h, fetchCall({ path: "~/out.bin" }))).said).toMatchObject({ name: "out.bin", size: 4 });
    expect(Buffer.concat(sent).toString()).toBe("made");
    sent = [];
    expect((await go(h, fetchCall({ job: c.id }))).said).toMatchObject({ name: "output.txt" });
    expect(Buffer.concat(sent).toString().trim().split("\n")).toHaveLength(20000);
    expect(asked).toHaveLength(1);
  });

  it("★ is asked about when its path names a place of keys or passwords, unless the person chose not to be asked", async () => {
    const h = handler();
    for (const path of ["~/.ssh/id_rsa", "C:\\Users\\me\\.aws\\credentials", "proj/.env"]) expect((await h.prepare(fetchCall({ path }))).asks).toHaveLength(1);
    expect((await h.prepare(fetchCall({ path: "~/a.txt" }))).asks).toEqual([]);
    writeFileSync(join(home, ".env"), "A=1");
    const c = fetchCall({ path: ".env" });
    const p = await h.prepare(c);
    expect(await p.asksNow!()).toHaveLength(1);
    await h.run(c, p, ctx({ asked: true, option: true }));
    expect(Buffer.concat(sent).toString()).toBe("A=1");
    expect((await h.prepare(fetchCall({ path: ".env" }))).asks).toEqual([]);
  });

  it("is no folder, nothing that is not there, and nothing over the deployment's size", async () => {
    writeFileSync(join(home, "a"), "12345");
    chmodSync(join(home, "a"), 0o600);
    for (const c of [fetchCall({ path: home }), fetchCall({ path: "none" }), fetchCall({ path: "a" }, { maxBytes: 4 })]) await expect(go(handler(), c)).rejects.toThrow();
    expect(sent).toEqual([]);
  });
});

// Needs a PowerShell: QUVI_TEST_PWSH names one.
describe.skipIf(!pwsh)("PowerShell", () => {
  const said = async (script: string) => {
    host = { name: "powershell", program: pwsh!, env: { ...process.env, DOTNET_SYSTEM_GLOBALIZATION_INVARIANT: "1" }, home };
    const j = await shell.start({ id: `p${++n}`, conversation: "c1", grant: "g", script, dir: home });
    await j.done;
    return { out: j.out.toString().trim(), err: j.err.toString(), code: j.end!.exitCode };
  };

  it("runs a script of several lines in its own words, and tells how it ended", async () => {
    expect(await said('$a = "한글"\n"$a `"q`""\nGet-Location | % Path')).toMatchObject({ out: `한글 "q"\n${home}`, code: 0 });
    expect(await said("exit 7")).toMatchObject({ code: 7 });
    expect(await said("/bin/sh -c 'exit 5'")).toMatchObject({ code: 5 });
    const failed = await said("Get-Item nope");
    expect(failed.code).toBe(1);
    expect(failed.err).toContain("nope");
    expect((await said("[pscustomobject]@{A='x'*150;B=1} | Format-Table")).out).toContain("x".repeat(150));
  }, 60_000);

  it("reads a script without running it", async () => {
    host = { name: "powershell", program: pwsh!, env: { ...process.env, DOTNET_SYSTEM_GLOBALIZATION_INVARIANT: "1" }, home };
    const p = await readParts(host, `Set-Content ${home}/ran 1; rm "$x"`);
    expect(p!.commands.map((c) => c.n)).toEqual(["Set-Content", "rm"]);
    expect(existsSync(join(home, "ran"))).toBe(false);
  }, 30_000);
});

// The grant's kind is written in its id, which is all the server knows of it.
it("a grant of the command line says so in its id", () => {
  const g: UseGrant = grants.add({ thing: "shell", name: null, scope: "conversation", conversation: "c1", title: "", ask: "risky" }, policy.grant as never);
  expect(g.id).toMatch(/^shell-[0-9a-f]{12}$/);
});
