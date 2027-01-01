import { mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { answer, type Area, barPlace, Looks, No, parseTold, request, wanted } from "../src/core/pcControl";
import type { UseGrant } from "../src/core/pcUse";
import { type PendingCall, type Prepared, RefusedByPerson, type RunContext } from "../src/main/relay/callKinds";
import { CommandKeep } from "../src/main/pcUse/commandKeep";
import { runHands } from "../src/main/pcControl/runHands";
import { pcControlCalls, type PcControlDeps } from "../src/main/relay/pcControlCalls";

const OPEN = { clicking: true, allow: [], block: [], hideApp: false };
const ASKS = {
  why: "보려고", said: null, about: { server: "https://chat.example.com", model: "m", viewers: [] },
  policy: {
    blocked: [], heldOnly: false, maxBytes: null, grant: { scope: "conversation", subfolders: true, standingAllowed: true, standingDays: null },
    change: { readingOnly: false }, look: { words: [], labels: [], forms: [], unreadable: "ask" },
  },
};
const AREA: Area = { window: "7-9", frame: [100, 50, 2000, 1000], rect: [100, 50, 2000, 1000], size: [1000, 500] };

let n = 0;
const call = (tool: string, args: object, conversation = "c1"): PendingCall => ({
  id: `${++n}`, tool, args: { turn: "t1", windows: OPEN, ...ASKS, ...args }, domain: "pc", conversation: { id: conversation, title: "T" }, createdAt: "", expiresAt: new Date(Date.now() + 60_000).toISOString(),
});
const told = (o: object, picture = "png") => Buffer.concat([Buffer.from(`${JSON.stringify(o)}\n`), Buffer.from(picture)]);

/** The app with a helper made up: what it was asked, and what it answers. */
function app(helper: (asked: any, stopped: (stop: () => void) => void) => Promise<Buffer> | Buffer, more: Partial<PcControlDeps> = {}) {
  const asked: any[] = [];
  const held = new Set<string>();
  const wants: string[][] = [];
  const control = pcControlCalls({
    able: true, locked: () => false, secretUp: () => false, app: 42, show: async () => undefined, rest: () => undefined,
    holds: (id) => held.has(id),
    anyBlocked: () => true,
    blocked: async (paths) => paths.map((p) => p.startsWith("C:\\closed")),
    grants: async (_c, w) => {
      wants.push(w.things);
      return w.things.map((thing) => {
        held.add(`${thing}-1`);
        return { id: `${thing}-1`, thing } as UseGrant;
      });
    },
    run: async (line, stopped) => {
      asked.push(JSON.parse(line));
      return helper(asked.at(-1), stopped);
    },
    ...more,
  });
  let cancel: () => void = () => undefined;
  const run = async (c: PendingCall) => {
    const p: Prepared = await control.handler.prepare(c);
    const ctx = { cancelled: false, asked: false, option: false, onCancel: (f: () => void) => void (cancel = f) } as unknown as RunContext;
    const r = (await control.handler.run(c, p, ctx)) as { stdout: string; contentBase64?: string };
    return { said: JSON.parse(r.stdout), picture: r.contentBase64 };
  };
  return { asked, control, held, wants, run, cancel: () => cancel() };
}

// boundary — what the deployment closed is refused on the PC before anything is done, and a request that says nothing of an option has it closed.
// Rule: PCU-C6
describe("the options", () => {
  const steps = (s: object, windows: object = OPEN) => () => wanted("pc_act", { turn: "t", look: "l", steps: [s], windows, ...ASKS });
  it("close clicking by itself, and leave the pointer, the wheel and the keys", () => {
    for (const s of ["click", "double_click", "right_click"]) expect(steps({ do: s, x: 1, y: 1 }, { ...OPEN, clicking: false })).toThrow("no_clicking");
    expect(steps({ do: "drag", x: 1, y: 1, to_x: 2, to_y: 2 }, { ...OPEN, clicking: false })).toThrow("no_clicking");
    for (const s of [{ do: "move", x: 1, y: 1 }, { do: "scroll", x: 1, y: 1, down: 3 }, { do: "key", keys: "enter" }]) expect(steps(s, { ...OPEN, clicking: false })).not.toThrow();
    expect(steps({ do: "click", x: 1, y: 1 }, {})).toThrow("no_clicking");
  });

  it("refuse what is no step, and a point without its picture", () => {
    for (const s of [{ do: "run", x: 1 }, { do: "click", x: "1", y: 1 }, { do: "click", x: -1, y: 1 }, { do: "scroll", x: 1, y: 1 }, { do: "type", text: "" }, null]) expect(steps(s as object)).toThrow(No);
    expect(() => wanted("pc_act", { turn: "t", steps: [{ do: "click", x: 1, y: 1 }], windows: OPEN, ...ASKS })).toThrow("no_picture");
    expect(() => wanted("pc_look", { windows: OPEN, ...ASKS })).toThrow("bad_request");
  });

});

// invariant — nothing is seen or done without the person's grant for each thing it uses, up to the moment it leaves the PC; what stood in the
// line is judged again when its turn comes; and a locked PC is neither asked at nor used.
// Rule: PCU-I1, PCU-I8
describe("what the person allowed", () => {
  const act = (steps: object[], more: object = {}) => call("pc_act", { steps, ...more });

  it("is asked for by what the steps use, all at once", async () => {
    const a = app(() => told({ done: 1, area: AREA }));
    const { said } = await a.run(call("pc_look", { things: ["keyboard", "mouse", "shell"] }));
    await a.run(act([{ do: "key", keys: "enter" }, { do: "wait", ms: 1 }]));
    await a.run(act([{ do: "click", x: 1, y: 1 }], { look: said.look }));
    expect(a.wants).toEqual([["screen", "keyboard", "mouse"], ["screen", "keyboard"], ["screen", "mouse"]]);
    expect(said.granted).toEqual([{ id: "screen-1" }, { id: "keyboard-1" }, { id: "mouse-1" }]);
  });

  it("is refused by the person: nothing is done", async () => {
    const a = app(() => told({}), { grants: async () => Promise.reject(new RefusedByPerson("no")) });
    await expect(a.run(call("pc_look", {}))).rejects.toThrow("no");
    expect(a.asked).toEqual([]);
  });

  it("ends what runs when it is taken back, and what waited in the line is not begun", async () => {
    const a = app((_q, stopped) => new Promise((done) => stopped(() => done(told({ done: 1, why: "asked", area: AREA })))));
    const [one, two] = [a.run(act([{ do: "key", keys: "enter" }])), a.run(call("pc_look", { turn: "t2" }))];
    await new Promise((r) => setTimeout(r, 10));
    a.held.delete("keyboard-1");
    a.control.check();
    a.held.delete("screen-1");
    expect(await one).toEqual({ said: { granted: [{ id: "screen-1" }, { id: "keyboard-1" }], done: 1, of: 1, why: "ended" }, picture: undefined });
    expect((await two).said.why).toBe("ended");
    expect(a.asked).toHaveLength(1);
  });

  it("leaves another conversation's work alone when it was not the grant that ended", async () => {
    let end = () => undefined as void;
    const a = app((_q, stopped) => new Promise((done) => (stopped(() => done(told({ why: "asked" }))), (end = () => done(told({ area: AREA }))))));
    const look = a.run(call("pc_look", {}));
    await new Promise((r) => setTimeout(r, 10));
    a.control.check();
    end();
    expect((await look).said.look).toBeDefined();
  });

  it("is not asked for, and not used, while the PC is locked", async () => {
    let locked = true;
    const a = app((_q, stopped) => new Promise((done) => stopped(() => done(told({ done: 0, why: "asked", area: AREA })))), { locked: () => locked });
    expect((await a.run(call("pc_look", {}))).said.why).toBe("locked");
    expect(a.wants).toEqual([]);
    locked = false;
    const running = a.run(act([{ do: "key", keys: "enter" }]));
    await new Promise((r) => setTimeout(r, 10));
    locked = true;
    a.control.check();
    expect(await running).toMatchObject({ said: { why: "locked" }, picture: undefined });
    locked = false;
    expect((await Promise.race([a.run(act([{ do: "key", keys: "enter" }])), new Promise<any>((r) => setTimeout(() => (r({ said: { why: "runs" } }), a.control.stop()), 20))])).said.why).toBe("runs");
  });
});

// invariant — a window is judged by the app, and only a server that says so opens what is blocked.
// Rule: PCU-I13
describe("a window that shows a blocked folder", () => {
  it("is left alone unless the deployment turned that off", async () => {
    const a = app((q) => told({ done: q.steps.length }, ""));
    await a.run(call("pc_look", {}));
    await a.run(call("pc_look", { windows: { ...OPEN, places: false } }));
    expect(a.asked.map((q) => q.places)).toEqual([true, false]);
  });

  it("is not looked for where nothing is blocked, and is where the list cannot be read", async () => {
    let any = (): boolean => false;
    const a = app(() => told({ done: 0, area: AREA }), { anyBlocked: () => any() });
    expect((await a.run(call("pc_look", {}))).picture).toBeDefined();
    any = () => { throw new Error("the list cannot be read"); };
    await a.run(call("pc_look", {}));
    expect(a.asked.map((q) => q.places)).toEqual([false, true]);
  });

  it("does not leave when the first folder was blocked while the picture was taken", async () => {
    let any = false;
    const a = app(() => {
      any = true;
      return told({ done: 0, area: AREA, windows: [{ window: "1-1", title: "made up" }] });
    }, { anyBlocked: () => any });
    const r = await a.run(call("pc_look", {}));
    expect(r.picture).toBeUndefined();
    expect(r.said.why).toBe("places_unread");
    expect(JSON.stringify(r.said)).not.toContain("made up");
  });

  const helper = (script: string, closed: (paths: readonly string[]) => Promise<boolean[]>) => {
    const file = join(mkdtempSync(join(tmpdir(), "hands-")), "helper.mjs");
    writeFileSync(file, `#!${process.execPath}\n${script}`, { mode: 0o755 });
    return runHands(file, "{}", () => undefined, closed);
  };
  // Asks once, then tells what it was told, and a picture that begins as a question does.
  const HELPER = String.raw`
    process.stdin.once("data", () => {
      process.stdin.once("data", (told) => process.stdout.write(JSON.stringify({ told: JSON.parse(told) }) + '\n{"ask":picture\n', () => process.exit()));
      process.stdout.write(JSON.stringify({ ask: ["C:/closed/a", "C:/b"], no: 7 }) + "\n");
    });`;

  it.skipIf(process.platform === "win32")("is asked about while the helper runs, and the picture after the answer is not taken for a question", async () => {
    const out = await helper(HELPER, async (paths) => paths.map((p) => p.startsWith("C:/closed")));
    expect(out.toString()).toBe('{"told":{"no":7,"closed":[true,false]}}\n{"ask":picture\n');
  });

  it.skipIf(process.platform === "win32")("is judged by the list that commands are kept out by, also under another name of the folder", async () => {
    let list = (): { path: string; id: string }[] => [{ path: "C:\\closed", id: "a:1" }];
    const keep = new CommandKeep({ programs: null, blocked: () => list(), needed: async () => [], real: async (p) => p.replace(/^C:.b$/i, "C:\\closed\\b"), file: "unused" });
    const said = async (): Promise<string> => (await helper(HELPER.replace("C:/b", "C:\\\\b"), (paths) => Promise.all(paths.map((p) => keep.holds(p))))).toString();
    expect(await said()).toContain('"closed":[true,true]}');
    list = () => [];
    expect(await said()).toContain('"closed":[false,false]}');
    list = () => { throw new Error("the list cannot be read"); };
    expect(await said()).toContain('"closed":[]}');
  });

  it.skipIf(process.platform === "win32")("is told as unknown where the app cannot judge", async () => {
    const out = await helper(HELPER, async () => Promise.reject(new Error("unread")));
    expect(out.toString()).toContain('{"told":{"no":7,"closed":[]}}');
  });
});

// invariant — once the person took over, nothing more is done for that turn, and the next turn may again.
// Rule: PCU-I8
describe("a turn the person stopped", () => {
  const click = (turn: string) => call("pc_act", { turn, look: undefined, steps: [{ do: "key", keys: "enter" }] });

  it("does nothing more, whether the helper saw the hand or the button was pressed", async () => {
    let why: string | undefined = "person";
    const a = app(() => told({ done: 0, why }, ""));
    expect((await a.run(click("t1"))).said.why).toBe("person");
    expect((await a.run(click("t1"))).said.why).toBe("stopped");
    expect((await a.run(call("pc_look", { turn: "t1" }))).said.why).toBe("stopped");
    why = undefined;
    expect((await a.run(click("t2"))).said).toMatchObject({ done: 0, of: 1 });
    a.control.stop();
    expect((await a.run(click("t2"))).said.why).toBe("stopped");
    expect(a.asked).toHaveLength(2);
  });

  it("goes on after a look the person's busy hand only held up", async () => {
    let first = true;
    const a = app(() => (first ? ((first = false), told({ done: 0, why: "busy" }, "")) : told({ done: 1 }, "")));
    expect((await a.run(click("t1"))).said.why).toBe("busy");
    expect((await a.run(click("t1"))).said.done).toBe(1);
  });

  it("ends the helper at once, and what waited behind it is not begun", async () => {
    const a = app((_asked, stopped) => new Promise((done) => stopped(() => done(told({ done: 0, why: "asked", area: AREA })))));
    const one = a.run(click("t1"));
    const two = a.run(click("t1"));
    await new Promise((r) => setTimeout(r, 10));
    a.cancel();
    a.control.stop();
    expect(await one).toMatchObject({ said: { done: 0, of: 1, why: "asked" }, picture: undefined });
    expect((await two).said.why).toBe("stopped");
    expect(a.asked).toHaveLength(1);
  });
});

// boundary — a picture goes only to the conversation that asked, and none is taken while the person types a secret.
// Rule: PCU-I9
describe("a picture", () => {
  it("is told by an id that only its own conversation can point into", async () => {
    const a = app((q) => told({ done: q.steps.length, area: AREA, pointer: [1100, 550], windows: [] }));
    const look = await a.run(call("pc_look", { window: "7-9" }));
    expect(look.said).toMatchObject({ width: 1000, height: 500, window: "7-9", pointer: [500, 250] });
    expect(Buffer.from(look.picture!, "base64").toString()).toBe("png");
    const act = { look: look.said.look, steps: [{ do: "click", x: 1, y: 2 }] };
    expect((await a.run(call("pc_act", act, "other"))).said.why).toBe("no_picture");
    expect((await a.run(call("pc_act", act))).said.done).toBe(1);
    expect(a.asked[1]).toMatchObject({ app: 42, area: AREA, window: "7-9", look: { window: "7-9" }, steps: act.steps });
  });

  it("is not taken, and one already taken does not leave, while a secret is typed", async () => {
    let up = true;
    const a = app(() => ((up = true), told({ area: AREA })), { secretUp: () => up });
    expect((await a.run(call("pc_look", {}))).said.why).toBe("secret");
    expect(a.asked).toEqual([]);
    up = false;
    expect(await a.run(call("pc_look", {}))).toMatchObject({ said: { why: "secret" }, picture: undefined });
  });
});

describe("what is told", () => {
  it("arrives whole however many windows there are", () => {
    const windows = Array.from({ length: 60 }, (_, i) => ({ window: `${i}-1`, title: "창".repeat(300), program: "a.exe", front: i === 0, minimized: false }));
    const said = answer(wanted("pc_look", { turn: "t", windows: OPEN, ...ASKS }), { windows, area: AREA, pointer: [0, 0], screens: 2 }, "id", []);
    expect(Buffer.byteLength(said)).toBeLessThan(16_000);
    const read = JSON.parse(said);
    expect(read.windows.length + read.windowsLeftOut).toBe(60);
    expect(read.windows[0].front).toBe(true);
    expect(read.pointer).toBeUndefined();
  });

  it("is read only when the helper answered", () => {
    expect(parseTold(Buffer.alloc(0))).toBeNull();
    expect(parseTold(Buffer.from("[]\n"))).toBeNull();
    expect(parseTold(Buffer.from('{"done":1}\n'))).toEqual({ told: { done: 1 }, picture: null });
  });

  it("asks for no window to come forward for a look alone", () => {
    const q = request(wanted("pc_look", { turn: "t", windows: OPEN, ...ASKS, window: "1-2" }), null, 1, 0) as any;
    expect([q.window, q.look.window]).toEqual([null, "1-2"]);
  });

  it("keeps the pictures' places up to a number", () => {
    const l = new Looks();
    const first = l.keep("c", AREA);
    for (let i = 0; i < 100; i++) l.keep("c", AREA);
    expect(() => l.area("c", first)).toThrow("no_picture");
  });
});

it("the bar stands where no step goes", () => {
  const area = { x: 0, y: 0, width: 1600, height: 900 };
  const size = { width: 380, height: 84 };
  expect(barPlace(area, size, [])).toMatchObject({ x: 1204, y: 800 });
  expect(barPlace(area, size, [{ x: 1500, y: 850 }])).toMatchObject({ x: 16, y: 800 });
  expect(barPlace(area, size, [{ x: 1500, y: 850 }, { x: 30, y: 850 }])).toMatchObject({ x: 1204, y: 16 });
});
