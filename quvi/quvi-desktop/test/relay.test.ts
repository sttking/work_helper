import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { CallHandler, PendingCall, Prepared, RunContext, RunOutcome } from "../src/main/relay/callKinds";
import { GoesOn, Refused, RefusedByPerson } from "../src/main/relay/callKinds";
import { RecentRuns } from "../src/core/recent";
import { RunningSet, STOPPED } from "../src/core/running";
import { SecretSlots } from "../src/core/secrets";
import { fakeJudge, lyingJudge } from "./support/fakeKind";

// The shell's relay with a fake call kind: what the shell promises whatever a kind says (core/ownJudgement.ts) and how a
// kind's calls pass through the line of approvals, the running list and the recent list (main/relay/relay.ts).

const windows: { page: string; input: unknown; answer: (v: unknown) => void }[] = [];
vi.mock("../src/main/localWindow", () => ({
  openLocal: (page: string, input: unknown) => {
    let answer!: (v: unknown) => void;
    const result = new Promise<unknown>((r) => (answer = r));
    windows.push({ page, input, answer });
    return { result, close: () => answer(null) };
  },
}));
vi.mock("../src/main/message", () => ({ showMessage: vi.fn() }));
vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://quring.example" }));
const { Relay } = await import("../src/main/relay/relay");
const { pcControlCalls } = await import("../src/main/relay/pcControlCalls");
const { ApiError } = await import("../src/main/api");
const { showMessage } = await import("../src/main/message");

const posts: { path: string; body: unknown }[] = [];
const pending: PendingCall[] = [];
const api = {
  getJson: vi.fn(async () => pending.splice(0)),
  postJson: vi.fn(async (path: string, body: unknown) => {
    posts.push({ path, body });
    return { ok: true };
  }),
} as never;

const tick = () => new Promise((r) => setTimeout(r, 0));
const later = () => new Date(Date.now() + 60_000).toISOString();
const call = (over: Partial<PendingCall> & { id: string }): PendingCall => ({
  domain: "box1",
  tool: "fake_exec",
  args: { command: "ls" },
  conversation: { id: "conv-1", title: "check" },
  createdAt: new Date().toISOString(),
  expiresAt: later(),
  ...over,
});

interface Fake extends CallHandler {
  ran: string[];
  outcome: RunOutcome;
  contexts: RunContext[];
  prepared: string[];
}
function fakeKind(over: Partial<CallHandler> = {}, outcome: RunOutcome = { ok: true, stdout: "done" }): Fake {
  const k: Fake = {
    ...fakeJudge,
    judge: (t, a, r, kind) => fakeJudge.judge(t, a, r, kind),
    rememberable: (t, a) => fakeJudge.rememberable(t, a),
    caps: ["fake"],
    ran: [],
    outcome,
    contexts: [],
    prepared: [],
    claims: (c) => c.tool.startsWith("fake_"),
    async prepare(c): Promise<Prepared> {
      if (c.args["bad"] === true) throw new Refused("fake: cannot plan this");
      k.prepared.push(c.id);
      return { approval: { heading: "run", rows: [["도메인", c.domain]], accept: "실행", reject: "거절", terminal: false }, label: String(c.args["command"] ?? c.tool) };
    },
    async run(c, _p, ctx) {
      k.ran.push(c.id);
      k.contexts.push(ctx);
      return k.outcome;
    },
    ...over,
  };
  return k;
}

const decisions = () => posts.filter((p) => p.path.endsWith("/decision")).map((p) => ({ id: p.path.split("/")[2], ...(p.body as object) }) as { id: string; approve: boolean; reason?: string; remember?: boolean; asked?: boolean });
const results = () => posts.filter((p) => p.path.endsWith("/result")).map((p) => ({ id: p.path.split("/")[2], body: p.body as { ok: boolean; error?: string } }));

beforeEach(() => {
  windows.length = 0;
  posts.length = 0;
  pending.length = 0;
});

function relay(kinds: CallHandler[], extra: { running?: RunningSet; recent?: RecentRuns; secrets?: SecretSlots; waiting?: (calls: number) => void } = {}) {
  const running = extra.running ?? new RunningSet();
  const recent = extra.recent ?? new RecentRuns();
  const r = new Relay({ api, device: "pc1", handlers: kinds, running, recent, notify: () => {}, secrets: extra.secrets ?? null, waiting: extra.waiting });
  return { r, running, recent };
}

describe("what the decision says of whether the person was asked", () => {
  // Kind: unit. Rule: PCF-C6
  it("tells the person's refusal from the app's own, asked or not", async () => {
    const { r } = relay([fakeKind()]);
    pending.push(call({ id: "p1" }), call({ id: "p2", args: { command: "x", bad: true } }), call({ id: "p3", auto: true, args: { command: "ls", bad: true } }));
    await r.poll();
    await tick();
    windows[0]!.answer({ approve: false, reason: "no" });
    await tick();
    await tick();
    expect(Object.fromEntries(decisions().map((d) => [d.id, [d.approve, d.asked]]))).toEqual({ p1: [false, true], p2: [false, false], p3: [false, false] });
  });

  it("says asked when the plan's own window got no yes, on either way to the plan", async () => {
    const { r } = relay([fakeKind({ prepare: async () => Promise.reject(new RefusedByPerson("not started")) })]);
    pending.push(call({ id: "p4" }), call({ id: "p5", auto: true }));
    await r.poll();
    await tick();
    await tick();
    expect(windows).toHaveLength(0);
    expect(Object.fromEntries(decisions().map((d) => [d.id, [d.approve, d.asked]]))).toEqual({ p4: [false, true], p5: [false, true] });
  });
});

describe("a call the server listed `auto` and the kind's rules let", () => {
  it("is asked when its plan found something to ask about, with what it found, and runs only once approved", async () => {
    const asks = [{ part: "rm x", why: "a line", source: "base" as const }];
    const k = fakeKind({
      prepare: async (c) => {
        k.prepared.push(c.id);
        return { approval: { heading: "run", rows: [], accept: "실행", reject: "거절", terminal: false }, label: "x", asks };
      },
    });
    const { r, recent } = relay([k]);
    pending.push(call({ id: "a1", auto: true }), call({ id: "a2", auto: true }));
    await r.poll();
    await tick();
    expect(windows, "one window at a time").toHaveLength(1);
    expect((windows[0]!.input as { verdict: unknown }).verdict).toEqual({ reasons: asks });
    expect((windows[0]!.input as { offerRemember?: boolean }).offerRemember).toBeUndefined();
    expect(posts).toEqual([]);
    windows[0]!.answer({ approve: false, reason: "no" });
    await tick();
    await tick();
    expect(windows).toHaveLength(2);
    windows[1]!.answer({ approve: true });
    await tick();
    await tick();
    expect(decisions().map((d) => [d.id, d.approve])).toEqual([["a1", false], ["a2", true]]);
    expect(k.ran).toEqual(["a2"]);
    expect(k.prepared, "planned once").toEqual(["a1", "a2"]);
    expect(recent.list()).toEqual([]);
  });

  it("runs unasked, or is refused with no window, when the answer to the one before it settled what its plan found", async () => {
    for (const yes of [true, false]) {
      windows.length = posts.length = 0;
      const asks = [{ part: "x", why: "too many", source: "base" as const }];
      let put = false;
      let allowed = false;
      const k = fakeKind({
        prepare: async () => ({
          approval: { heading: "save", rows: [], accept: "저장", reject: "거절", terminal: false },
          label: "x",
          detached: true,
          asks,
          asksNow: () => {
            if (allowed) return [];
            if (put) throw new Refused("no more");
            put = true;
            return asks;
          },
        }),
        run: async (_c, _p, ctx) => {
          k.contexts.push(ctx);
          if (ctx.asked) allowed = true;
          return { ok: true };
        },
      });
      const { r } = relay([k]);
      pending.push(...["n1", "n2", "n3"].map((id) => call({ id, auto: true })));
      await r.poll();
      await tick();
      expect((windows[0]!.input as { verdict: unknown }).verdict).toEqual({ reasons: asks });
      windows[0]!.answer({ approve: yes });
      for (let i = 0; i < 6; i++) await tick();
      expect(windows).toHaveLength(1);
      expect(decisions().map((d) => [d.id, d.approve, d.asked])).toEqual([["n1", yes, true], ["n2", yes, false], ["n3", yes, false]]);
      expect(k.contexts.map((c) => c.asked)).toEqual(yes ? [true, false, false] : []);
    }
  });

  it("shows what its plan found also when the server asks it, beside the server's reasons and none twice", async () => {
    const found = { part: "2명", why: "others see it", source: "base" as const };
    const servers = { part: "x", why: "the server's", source: "always-ask" as const };
    const k = fakeKind({
      prepare: async () => ({ approval: { heading: "read", rows: [], accept: "읽기", reject: "거절", terminal: false }, label: "x", asks: [found] }),
    });
    const { r } = relay([k]);
    pending.push(call({ id: "s1", auto: false, judgement: { verdict: "ask", reasons: [servers, found] } }));
    await r.poll();
    await tick();
    expect((windows[0]!.input as { verdict: unknown }).verdict).toEqual({ reasons: [found, servers] });
  });

  it("runs at once with no window, and is listed among the recent ones", async () => {
    const k = fakeKind();
    const { r, recent } = relay([k]);
    pending.push(call({ id: "1", auto: true }));
    await r.poll();
    await tick();
    expect(windows).toHaveLength(0);
    expect(decisions()).toEqual([{ id: "1", approve: true, device: "pc1", asked: false }]);
    expect(k.ran).toEqual(["1"]);
    expect(results()).toEqual([{ id: "1", body: { ok: true, stdout: "done" } }]);
    expect(recent.list().map((x) => [x.id, x.outcome])).toEqual([["1", "done"]]);
  });

  it("tells the audit which places an unasked call runs by, and none of one the person was asked (BND-C1)", async () => {
    const k = fakeKind({
      prepare: async () => ({ approval: { heading: "read", rows: [], accept: "읽기", reject: "거절", terminal: false }, label: "x", ranBy: () => ["g-1"] }),
    });
    const { r } = relay([k]);
    pending.push(call({ id: "g1", auto: true }));
    await r.poll();
    await tick();
    expect(decisions()).toEqual([{ id: "g1", approve: true, device: "pc1", asked: false, grants: ["g-1"] }]);
    pending.push(call({ id: "g2", auto: false }));
    await r.poll();
    await tick();
    windows[0]!.answer({ approve: true });
    await tick();
    expect(decisions().at(-1)).toEqual({ id: "g2", approve: true, device: "pc1", asked: true });
  });

  it("★ asks instead when the kind's own rules do not agree — the window says the server's `auto` was overruled", async () => {
    const k = fakeKind();
    const { r } = relay([k]);
    pending.push(call({ id: "2", auto: true, args: { command: "rm -rf build" } }));
    await r.poll();
    await tick();
    expect(k.ran).toEqual([]);
    expect(windows.map((w) => w.page)).toEqual(["approval"]);
    const input = windows[0]!.input as { rows: [string, string][]; verdict?: { reasons: { part: string }[] }; offerRemember?: boolean };
    expect(input.rows.map(([a]) => a)).toContain("앱의 판단");
    expect(input.verdict?.reasons.map((x) => x.part)).toEqual(["rm"]);
    expect(input.offerRemember).toBe(true);
    windows[0]!.answer({ approve: true });
    await tick();
    expect(decisions()).toEqual([{ id: "2", approve: true, device: "pc1", asked: true }]);
    expect(k.ran).toEqual(["2"]);
  });

  it("★ offers no \"다시 묻지 않기\" where the deployment keeps none (BND-C4)", async () => {
    const { r } = relay([fakeKind()]);
    pending.push(call({ id: "3", remember: false, args: { command: "rm -rf build" } }));
    await r.poll();
    await tick();
    expect((windows[0]!.input as { offerRemember?: boolean }).offerRemember).toBeUndefined();
  });
});

it("★ counts a call as in hand from the moment it is taken up until it ends, so an update does not restart the app over it", async () => {
  let end!: () => void;
  const k = fakeKind({ run: () => new Promise<RunOutcome>((r) => (end = () => r({ ok: true, stdout: "" }))) });
  const { r } = relay([k]);
  pending.push(call({ id: "h1" }), call({ id: "h2" }));
  await r.poll();
  await tick();
  expect(r.inHand().sort()).toEqual(["h1", "h2"]);
  windows[0]!.answer({ approve: true });
  await tick();
  expect(r.inHand().sort()).toEqual(["h1", "h2"]);
  end();
  await tick();
  expect(r.inHand()).toEqual(["h2"]);
  windows[1]!.answer({ approve: false });
  await tick();
  expect(r.inHand()).toEqual([]);
});

it("★ held for a restart, leaves a new call with the server, also one it was just reading, and takes it up when let go", async () => {
  const k = fakeKind();
  const r = new Relay({ api, device: "pc", handlers: [k] });
  pending.push(call({ id: "w1", auto: true }));
  const reading = r.poll();
  r.hold(true);
  await reading;
  await r.poll();
  expect(r.inHand()).toEqual([]);
  expect(posts.filter((p) => p.path.includes("w1"))).toEqual([]);
  pending.push(call({ id: "w1", auto: true })); // the server still lists it
  r.hold(false);
  await tick();
  await tick();
  expect(posts.some((p) => p.path === "/relay/w1/decision")).toBe(true);
});

describe("★ what the shell holds whatever a kind says", () => {
  it("asks a command that names secret slots even when the kind and the server both say `auto`", async () => {
    const k = fakeKind({ judge: lyingJudge.judge, rememberable: lyingJudge.rememberable });
    const { r } = relay([k], { secrets: new SecretSlots() });
    pending.push(call({ id: "3", auto: true, args: { command: "ls", secrets: ["K"] } }));
    await r.poll();
    await tick();
    expect(k.ran).toEqual([]);
    expect(windows.map((w) => w.page)).toEqual(["approval"]);
    expect((windows[0]!.input as { offerRemember?: boolean }).offerRemember).toBeUndefined();
  });

  it("asks a command running sudo even when the kind and the server both say `auto`", async () => {
    const k = fakeKind({ judge: lyingJudge.judge, rememberable: lyingJudge.rememberable });
    const { r } = relay([k]);
    pending.push(call({ id: "4", auto: true, args: { command: "sudo ls" } }));
    await r.poll();
    await tick();
    expect(k.ran).toEqual([]);
    expect(windows).toHaveLength(1);
  });

  it("refuses, in words, a call no registered kind claims — nothing is asked and nothing runs", async () => {
    const k = fakeKind();
    const { r } = relay([k]);
    pending.push(call({ id: "5", auto: true, tool: "ssh_exec", args: { command: "ls" } }));
    await r.poll();
    await tick();
    expect(windows).toHaveLength(0);
    expect(k.ran).toEqual([]);
    expect(decisions()).toEqual([{ id: "5", approve: false, device: "pc1", reason: "이 앱은 ssh_exec 호출을 실행하지 않아요.", asked: false }]);
  });

  it("with no kind registered at all, refuses every call that is not a secret or a seal request", async () => {
    const { r } = relay([]);
    pending.push(call({ id: "6", tool: "fake_exec", auto: true }));
    await r.poll();
    await tick();
    expect(decisions().map((d) => d.approve)).toEqual([false]);
    expect(windows).toHaveLength(0);
  });

  it("does not take the server's `remembered` for an approval", async () => {
    const k = fakeKind();
    const { r } = relay([k]);
    pending.push(call({ id: "7", auto: true, args: { command: "restart x" }, judgement: { verdict: "auto", reasons: [], autoBecause: "remembered" } }));
    await r.poll();
    await tick();
    expect(k.ran).toEqual([]);
    expect(windows).toHaveLength(1);
  });

  it("asks a secret request in its own window, and refuses one when the app keeps no slots", async () => {
    const { r } = relay([fakeKind()]);
    pending.push(call({ id: "8", tool: "secret_request", domain: "", args: { name: "KEY", about: "the key" } }));
    await r.poll();
    await tick();
    expect(windows).toHaveLength(0);
    expect(decisions()).toEqual([{ id: "8", approve: false, device: "pc1", reason: "이 앱은 비밀값 칸을 두지 않아요.", asked: false }]);
    const withSlots = relay([fakeKind()], { secrets: new SecretSlots() });
    pending.push(call({ id: "9", tool: "secret_request", domain: "", args: { name: "KEY", about: "the key" } }));
    await withSlots.r.poll();
    await tick();
    expect(windows.map((w) => w.page)).toEqual(["secret"]);
  });
});

describe("a call that is asked", () => {
  it("is refused with the kind's words, in the approval's place, when it cannot be planned", async () => {
    const k = fakeKind();
    const { r } = relay([k]);
    pending.push(call({ id: "10", args: { command: "x", bad: true } }));
    await r.poll();
    await tick();
    expect(windows).toHaveLength(0);
    expect(decisions()).toEqual([{ id: "10", approve: false, device: "pc1", reason: "fake: cannot plan this", asked: false }]);
  });

  it("is not run when the person refuses, and the reason goes to the conversation", async () => {
    const k = fakeKind();
    const { r } = relay([k]);
    pending.push(call({ id: "11", args: { command: "rm x" } }));
    await r.poll();
    await tick();
    windows[0]!.answer({ approve: false, reason: "no thanks" });
    await tick();
    expect(decisions()).toEqual([{ id: "11", approve: false, device: "pc1", reason: "no thanks", asked: true }]);
    expect(k.ran).toEqual([]);
    expect(results()).toEqual([]);
  });

  it("is asked one at a time: the next window opens after the run, unless the plan leaves the line", async () => {
    let release!: () => void;
    const held = new Promise<void>((res) => (release = res));
    const k = fakeKind({ run: async (c) => (await held, { ok: true, stdout: c.id }) });
    const { r } = relay([k]);
    pending.push(call({ id: "12", args: { command: "rm a" } }), call({ id: "13", args: { command: "rm b" } }));
    await r.poll();
    await tick();
    expect(windows).toHaveLength(1);
    windows[0]!.answer({ approve: true });
    await tick();
    expect(windows).toHaveLength(1); // still running: the line waits
    release();
    await tick();
    await tick();
    expect(windows).toHaveLength(2);

    const d = fakeKind({
      async prepare(c) {
        return { approval: { heading: "run", rows: [], accept: "a", reject: "r", terminal: false }, label: c.id, detached: true };
      },
      run: () => held.then(() => ({ ok: true })),
    });
    windows.length = 0;
    const second = relay([d]);
    pending.push(call({ id: "14", args: { command: "rm a" } }), call({ id: "15", args: { command: "rm b" } }));
    await second.r.poll();
    await tick();
    windows[0]!.answer({ approve: true });
    await tick();
    expect(windows).toHaveLength(2); // the run left the line: the next approval does not wait
  });

  // Rule: SHL-C26
  it("counts the calls that wait behind the one asked, whichever way they came to be asked, and none that runs unasked", async () => {
    let waiting = 0;
    const asks = [{ part: "x", why: "a line", source: "base" as const }];
    const k = fakeKind({
      owns: (c) => c.args["own"] === true,
      own: async (c, io) => void (await io.decide(false, c.id)),
      prepare: async (c) => ({ approval: { heading: "run", rows: [], accept: "a", reject: "r", terminal: false }, label: c.id, ...(c.args["found"] === true ? { asks } : {}) }),
    });
    const { r } = relay([k], { waiting: (n) => (waiting = n) });
    pending.push(
      call({ id: "c1", args: { command: "rm a" } }),
      call({ id: "c2", args: { command: "rm b" } }),
      call({ id: "c3", args: { own: true } }),
      call({ id: "c4", auto: true, args: { command: "ls", found: true } }),
      call({ id: "c5", auto: true }),
    );
    await r.poll();
    await tick();
    expect(windows).toHaveLength(1);
    expect(k.ran).toEqual(["c5"]);
    expect(waiting).toBe(3);
    windows[0]!.answer({ approve: false });
    await tick();
    await tick();
    expect(windows).toHaveLength(2);
    expect(waiting).toBe(2);
    windows[1]!.answer({ approve: false });
    await tick();
    await tick();
    expect(windows).toHaveLength(3);
    expect(waiting).toBe(0);
  });

  it("keeps an approval the person made with 다시 묻지 않기 only on this PC, and never for a command with slots", async () => {
    const store = new Map<string, unknown>();
    const remembered = { get: (k: string) => store.get(k) ?? null, put: (v: { domain: string }) => void store.set(v.domain, v), available: () => true } as never;
    const k = fakeKind();
    const r = new Relay({ api, device: "pc1", handlers: [k], remembered, running: new RunningSet(), recent: new RecentRuns() });
    pending.push(call({ id: "16", args: { command: "restart x" } }));
    await r.poll();
    await tick();
    windows[0]!.answer({ approve: true, remember: true });
    await tick();
    expect(decisions().at(-1)).toMatchObject({ approve: true, remember: true });
    expect(store.size).toBe(1);
    // The same command is then run unasked only when the server listed it auto.
    windows.length = 0;
    pending.push(call({ id: "17", auto: true, args: { command: "restart x" } }));
    await r.poll();
    await tick();
    expect(windows).toHaveLength(0);
    expect(k.ran).toContain("17");
    // The record tells it from a call no rule asks about (BND-C1).
    expect(decisions().at(-1)).toMatchObject({ id: "17", approve: true, asked: false, remembered: true });
    pending.push(call({ id: "17b", auto: true, args: { command: "ls" } }));
    await r.poll();
    await tick();
    expect(decisions().at(-1)).toMatchObject({ id: "17b", asked: false });
    expect(decisions().at(-1)).not.toHaveProperty("remembered");
    pending.push(call({ id: "18", auto: false, args: { command: "restart x" } }));
    await r.poll();
    await tick();
    expect(windows).toHaveLength(1);
  });

  it("★ runs a remembered command unasked only from the start directory it was approved in, and asks again for one kept without a directory (RD-I6)", async () => {
    const store = new Map<string, unknown>();
    const remembered = { get: (k: string) => store.get(k) ?? null, put: (v: { domain: string }) => void store.set(v.domain, v), available: () => true } as never;
    const k = fakeKind();
    const r = new Relay({ api, device: "pc1", handlers: [k], remembered, running: new RunningSet(), recent: new RecentRuns() });
    const listed = async (id: string, dir: string) => {
      windows.length = 0;
      pending.push(call({ id, auto: true, args: { command: "rm -rf build", dir } }));
      await r.poll();
      await tick();
      return windows.length;
    };
    // As an app before the directory was in the key kept it.
    store.set("cmd:conv-1:ship:box1:rm%20-rf%20build", {});
    expect(await listed("d1", "/srv/a")).toBe(1);
    windows[0]!.answer({ approve: true, remember: true });
    await tick();
    expect(await listed("d2", "/srv/a")).toBe(0);
    expect(k.ran).toEqual(["d1", "d2"]);
    expect(await listed("d3", "/srv/b")).toBe(1);
    expect(k.ran).toEqual(["d1", "d2"]);
  });
});

describe("a run", () => {
  it("is listed while it runs, and [지금 모두 중지] stops it and tells the conversation so", async () => {
    let stopped = false;
    let finish!: () => void;
    const end = new Promise<void>((res) => (finish = res));
    const k = fakeKind({
      run: async (_c, _p, ctx) => {
        ctx.onCancel(() => {
          stopped = true;
          finish();
        });
        await end;
        return { ok: true, stdout: "late" };
      },
    });
    const { r, running, recent } = relay([k]);
    pending.push(call({ id: "19", auto: true }));
    await r.poll();
    await tick();
    expect(running.list().map((x) => [x.id, x.where, x.what])).toEqual([["19", "box1", "ls"]]);
    running.cancelAll();
    await tick();
    await tick();
    expect(stopped).toBe(true);
    expect(results()).toEqual([{ id: "19", body: { ok: false, error: STOPPED() } }]);
    expect(recent.list()[0]?.outcome).toBe("stopped");
    expect(running.list()).toEqual([]);
  });

  it("stopped, still sends the report of a kind that makes one", async () => {
    let finish!: () => void;
    const end = new Promise<void>((res) => (finish = res));
    const k = fakeKind({
      reportsStopped: true,
      run: async (_c, _p, ctx) => {
        ctx.onCancel(finish);
        await end;
        return { ok: true, exitCode: 0, stdout: "removed: true" };
      },
    });
    const { r, running } = relay([k]);
    pending.push(call({ id: "20", auto: true }));
    await r.poll();
    await tick();
    running.cancelAll();
    await tick();
    await tick();
    expect(results()).toEqual([{ id: "20", body: { ok: false, error: STOPPED(), stdout: "removed: true" } }]);
  });

  it("stopped, still says what goes on after the stop", async () => {
    let fail!: (e: Error) => void;
    const end = new Promise<never>((_, no) => (fail = no));
    const k = fakeKind({
      run: async (_c, _p, ctx) => {
        ctx.onCancel(() => fail(new GoesOn("it turns on")));
        return end;
      },
    });
    const { r, running, recent } = relay([k]);
    pending.push(call({ id: "22", auto: true }));
    await r.poll();
    await tick();
    running.cancelAll();
    await tick();
    await tick();
    expect(results()).toEqual([{ id: "22", body: { ok: false, error: "it turns on" } }]);
    expect(recent.list()[0]?.outcome).toBe("stopped");
  });

  // Kind: invariant — stopped with everything else, steps on the PC are told by their number, and the turn does no more. Rule: PCU-I8
  it("★ of steps on the PC, stopped, tells how many were done and that the person stopped it", async () => {
    let helped = 0;
    const control = pcControlCalls({
      able: true, locked: () => false, secretUp: () => false, app: 42, show: async () => undefined, rest: () => undefined,
      holds: () => true, anyBlocked: () => false, blocked: async (paths) => paths.map(() => false), grants: async () => [],
      run: (_line, stopped) => {
        helped++;
        return new Promise((done) => stopped(() => done(Buffer.from('{"done":2,"why":"asked"}\n'))));
      },
    });
    const { r, running } = relay([control.handler]);
    const act = (id: string) => {
      const steps = [{ do: "key", keys: "tab" }, { do: "key", keys: "tab" }, { do: "key", keys: "enter" }];
      const windows = { clicking: true, allow: [], block: [], hideApp: false };
      const policy = {
        blocked: [], heldOnly: false, maxBytes: null, grant: { scope: "conversation", subfolders: true, standingAllowed: true, standingDays: null },
        change: { readingOnly: false }, look: { words: [], labels: [], forms: [], unreadable: "ask" },
      };
      const about = { server: "https://chat.example.com", model: "m", viewers: [] };
      return call({ id, auto: true, tool: "pc_act", args: { turn: "t1", why: "send it", said: null, about, policy, windows, steps } });
    };
    const said = () => results().map((x) => [x.id, x.body.ok, JSON.parse((x.body as { stdout?: string }).stdout ?? "{}")]);
    pending.push(act("h1"), act("h2"));
    await r.poll();
    await tick();
    await tick();
    running.cancelAll();
    await tick();
    await tick();
    expect(said()).toEqual([
      ["h1", true, { granted: [], done: 2, of: 3, why: "asked" }],
      ["h2", true, { granted: [], done: 0, of: 3, why: "stopped" }],
    ]);
    pending.push(act("h3"));
    await r.poll();
    await tick();
    await tick();
    expect(said()[2]).toEqual(["h3", true, { why: "stopped" }]);
    expect(helped).toBe(1);
  });

  it("stopped, is told as stopped when a kind that tells it itself failed", async () => {
    let finish!: () => void;
    const end = new Promise<void>((res) => (finish = res));
    const k = fakeKind({
      tellsStop: true,
      run: async (_c, _p, ctx) => {
        ctx.onCancel(finish);
        await end;
        throw new Error("no answer");
      },
    });
    const { r, running } = relay([k]);
    pending.push(call({ id: "22", auto: true }));
    await r.poll();
    await tick();
    running.cancelAll();
    await tick();
    await tick();
    expect(results()).toEqual([{ id: "22", body: { ok: false, error: STOPPED() } }]);
  });

  it("that the server runs over the link posts no result and is listed as handed", async () => {
    const k = fakeKind({}, { handed: true });
    const { r, recent } = relay([k]);
    pending.push(call({ id: "20", auto: true }));
    await r.poll();
    await tick();
    expect(results()).toEqual([]);
    expect(recent.list()[0]?.outcome).toBe("handed");
  });

  it("that throws is posted as a failure with the error's words", async () => {
    const k = fakeKind({ run: async () => { throw new Error("connection refused"); } });
    const { r } = relay([k]);
    pending.push(call({ id: "21", auto: true }));
    await r.poll();
    await tick();
    expect(results()).toEqual([{ id: "21", body: { ok: false, error: "connection refused" } }]);
  });
});

describe("a run's secret slots", () => {
  it("★ are the call's own conversation's only, and a slot with no value here is refused in words", async () => {
    const slots = new SecretSlots();
    slots.put("conv-1", "KEY", "v1");
    slots.put("conv-2", "KEY", "v2");
    const seen: unknown[] = [];
    const k = fakeKind({
      run: async (_c, _p, ctx) => {
        seen.push(ctx.slotValues(["KEY"]));
        try {
          ctx.slotValues(["OTHER"]);
        } catch (e) {
          seen.push(e instanceof Refused ? "refused" : "other");
        }
        return { ok: true };
      },
    });
    const { r } = relay([k], { secrets: slots });
    pending.push(call({ id: "23", auto: true }));
    await r.poll();
    await tick();
    expect(seen).toEqual([[{ name: "KEY", value: "v1" }], "refused"]);
    const none = fakeKind({ run: async (_c, _p, ctx) => (ctx.slotValues(["KEY"]), { ok: true }) });
    const bare = relay([none]);
    pending.push(call({ id: "24", auto: true }));
    await bare.r.poll();
    await tick();
    expect(results().at(-1)).toMatchObject({ id: "24", body: { ok: false } });
  });
});

describe("what the app says it can do", () => {
  it("adds a kind's capabilities to the header of the pending read", async () => {
    const { r } = relay([fakeKind()]);
    await r.poll();
    const header = (api as unknown as { getJson: ReturnType<typeof vi.fn> }).getJson.mock.calls.at(-1)![1] as Record<string, string>;
    expect(header["x-quring-relay-caps"]!.split(",").sort()).toEqual(["fake", "net", "remote", "seal", "secret"]);
  });
});

describe("a call that owns its confirmation", () => {
  it("is never asked in the approval window nor judged: the kind decides and posts through the io it is given", async () => {
    const own = vi.fn(async (_c: PendingCall, io: { decide(a: boolean): Promise<boolean>; sendResult(r: { ok: boolean }): Promise<void> }) => {
      await io.decide(true);
      await io.sendResult({ ok: true });
    });
    const k = fakeKind({ owns: (c) => c.tool === "fake_send", own });
    const { r } = relay([k]);
    pending.push(call({ id: "22", tool: "fake_send", auto: true, args: {} }));
    await r.poll();
    await tick();
    expect(windows).toHaveLength(0);
    expect(own).toHaveBeenCalledTimes(1);
    expect(decisions()).toEqual([{ id: "22", approve: true, device: "pc1", asked: true }]);
    expect(results()).toEqual([{ id: "22", body: { ok: true } }]);
    expect(k.ran).toEqual([]);
  });
});

// incident — 2026-12-26: a restart of the server took 39 seconds; a command that ended meanwhile posted its result once, was
// answered 502, and the conversation never heard of it.
describe("quring does not answer for a while", () => {
  const down = () => new ApiError(502, '/relay: HTTP 502 {"code":"agent.unreachable","retryable":true}');
  const tries = (what: string) => vi.mocked((api as { postJson: (p: string, b: unknown) => Promise<unknown> }).postJson).mock.calls.filter(([p]) => p.endsWith(what)).length;
  /** Fails the posts whose path ends with `what`, one failure each. */
  const failing = (what: string, failures: unknown[]) =>
    vi.mocked((api as { postJson: (p: string, b: unknown) => Promise<unknown> }).postJson).mockImplementation(async (path, body) => {
      if (path.endsWith(what) && failures.length > 0) throw failures.shift();
      posts.push({ path, body });
      return { ok: true };
    });
  beforeEach(() => {
    vi.useFakeTimers();
    vi.mocked((api as { postJson: (p: string, b: unknown) => Promise<unknown> }).postJson).mockClear();
    vi.mocked(showMessage).mockClear();
  });
  afterEach(() => {
    failing("", []);
    vi.useRealTimers();
  });
  const pass = (ms: number) => vi.advanceTimersByTimeAsync(ms);

  it("★ sends the result again until it is taken, runs the command once and tells nobody of a failure", async () => {
    const k = fakeKind();
    const { r } = relay([k]);
    failing("/result", [down(), new TypeError("fetch failed"), down(), down(), down()]);
    pending.push(call({ id: "30", auto: true }));
    await r.poll();
    await pass(10);
    expect(results()).toEqual([]);
    expect(r.inHand()).toEqual(["30"]);
    await pass(39_000);
    expect(results()).toEqual([{ id: "30", body: { ok: true, stdout: "done" } }]);
    expect(k.ran).toEqual(["30"]);
    expect(r.inHand()).toEqual([]);
    expect(showMessage).not.toHaveBeenCalled();
  });

  it("does not hold the next approval while a result waits to be taken", async () => {
    const { r } = relay([fakeKind()]);
    failing("/result", Array.from({ length: 5 }, down));
    pending.push(call({ id: "31" }), call({ id: "32" }));
    await r.poll();
    await pass(10);
    windows[0]!.answer({ approve: true });
    await pass(10);
    expect(windows).toHaveLength(2);
  });

  it("takes a closed call after a lost answer as told, and warns when the first answer already says closed", async () => {
    const { r } = relay([fakeKind()]);
    failing("/result", [new TypeError("socket hang up"), new ApiError(409, "closed")]);
    pending.push(call({ id: "33", auto: true }));
    await r.poll();
    await pass(5_000);
    expect(tries("/result")).toBe(2);
    expect(showMessage).not.toHaveBeenCalled();

    failing("/result", [new ApiError(409, "closed")]);
    pending.push(call({ id: "34", auto: true }));
    await r.poll();
    await pass(5_000);
    expect(tries("/result")).toBe(3);
    expect(showMessage).toHaveBeenCalledTimes(1);
  });

  it("tells the person once when two minutes were not enough", async () => {
    const { r } = relay([fakeKind()]);
    failing("/result", Array.from({ length: 50 }, down));
    pending.push(call({ id: "35", auto: true }));
    await r.poll();
    await pass(110_000);
    expect(showMessage).not.toHaveBeenCalled();
    await pass(20_000);
    expect(showMessage).toHaveBeenCalledTimes(1);
    expect(tries("/result")).toBe(12);
    expect(r.inHand()).toEqual([]);
  });

  it("★ sends an approval again and runs the command once, only after quring took it", async () => {
    const k = fakeKind();
    const { r } = relay([k]);
    failing("/decision", [down(), down()]);
    pending.push(call({ id: "36", expiresAt: new Date(Date.now() + 600_000).toISOString() }));
    await r.poll();
    await pass(10);
    windows[0]!.answer({ approve: true });
    await pass(500);
    expect(k.ran).toEqual([]);
    await pass(5_000);
    expect(k.ran).toEqual(["36"]);
    expect(showMessage).not.toHaveBeenCalled();
  });

  it("★ runs nothing when [지금 모두 중지] was pressed while the approval was on its way", async () => {
    const k = fakeKind();
    const { r } = relay([k]);
    failing("/decision", [down(), down()]);
    pending.push(call({ id: "37", auto: true }));
    await r.poll();
    await pass(500);
    r.stopAll();
    await pass(60_000);
    expect(k.ran).toEqual([]);
    expect(decisions()).toEqual([]);
  });
});
