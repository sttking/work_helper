import { mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { beforeEach, describe, expect, it } from "vitest";
import { pointsAt, turnOf } from "../src/core/cameraMove";
import { cameraNames, type Move, oneNamed, THINGS, type UseGrant } from "../src/core/pcUse";
import { wordsOf } from "../src/core/pcUseWords";
import { UseAsk } from "../src/main/pcUse/useAsk";
import { UseGrants } from "../src/main/pcUse/useGrants";
import type { PendingCall, RelayResult } from "../src/main/relay/callKinds";
import { pcCameraCalls } from "../src/main/relay/pcCameraCalls";
import { pcUseCalls } from "../src/main/relay/pcUseCalls";
import type { PcUseGrantInput } from "../src/shared/local";

// invariant: nothing of the PC is used before its person granted that thing in the app's window, and a grant opens the one thing it names,
// for the conversation or for all as the person chose, until it is taken back, runs out, or the deployment no longer lets it stand. Work
// that needs several things is asked about once. A camera is looked with only while its grant holds, up to the moment the picture leaves.
// Rule: PCU-I1, PCU-I2, PCU-C2, PCU-C3

const RULES = { scope: "conversation", subfolders: true, standingAllowed: true, standingDays: null } as const;
const policy = (over: object = {}) => ({
  blocked: [], heldOnly: false, maxBytes: null, grant: { ...RULES, ...over }, change: { readingOnly: false },
  look: { words: [], labels: [], forms: [], unreadable: "ask" },
});
const about = { server: "https://chat.example.com", model: "m", viewers: ["a1"] };
const PTZ = { pan: { min: -36000, max: 36000, step: 3600 }, tilt: { min: -18000, max: 18000, step: 3600 }, zoom: { min: 100, max: 500, step: 10 } };
const still: Move = { pan: null, tilt: null, zoom: null };

let n = 0;
let file: string;
let now: number;
let who: string | null;
let ended: string[];
let asked: PcUseGrantInput[];
let answer: unknown;
let grants: UseGrants;
let cameras: string[];
let shots: { camera: string; move: Move }[];
let whileShooting: () => void;
let whileWaiting: () => void;
let cancelled: boolean;

const call = (tool: string, args: object, conversation = "c1"): PendingCall =>
  ({ id: `call-${++n}`, server: "pc", domain: "", tool, args, conversation: { id: conversation, title: "회의" }, expiresAt: new Date(Date.now() + 60_000).toISOString(), auto: true }) as unknown as PendingCall;

beforeEach(() => {
  file = join(mkdtempSync(join(tmpdir(), "pc-use-")), "g.json");
  now = 1_000_000;
  who = "s ada";
  [ended, asked, shots] = [[], [], []];
  answer = null;
  cameras = ["Meeting Cam", "Laptop Cam"];
  whileShooting = whileWaiting = () => undefined;
  cancelled = false;
  grants = made();
});

const made = () => new UseGrants({ file, who: () => who, ended: (g, why) => ended.push(`${g.thing}:${why}`), now: () => now });
const ask = () =>
  new UseAsk({
    grants,
    blocks: true,
    open: (input) => {
      asked.push(input);
      return { result: Promise.resolve(answer), close: () => undefined } as never;
    },
    granted: () => undefined,
  });

function camera(window = ask()) {
  const h = pcCameraCalls({
    able: true,
    names: async () => cameras,
    photo: async (name, _c, move, mayStart) => {
      whileWaiting();
      mayStart();
      shots.push({ camera: name, move });
      whileShooting();
      return { jpeg: new Uint8Array([0xff, 0xd8, 0xff]), width: 2, height: 1, points: {}, cannot: [], atEnd: [] } as never;
    },
    stop: () => undefined,
    grant: async (c, a, names, wanted) => (await window.ask(c, [{ thing: "camera", names, name: wanted }], a))[0]!,
    grants: (c, p) => grants.of("camera", String(c.conversation.id), p.grant),
    holds: (id) => grants.holds(id),
  });
  return async (args: object = {}, conversation = "c1") => {
    const c = call("pc_camera_photo", { why: "보려고", about, policy: policy(), ...args }, conversation);
    const p = await h.prepare(c);
    const r = (await h.run(c, p, { onCancel: () => undefined, get cancelled() { return cancelled; } } as never)) as RelayResult;
    return { ...JSON.parse(r.stdout ?? "{}"), file: r.contentBase64 };
  };
}

describe("the grant", () => {
  it("★ is asked for once in a conversation, and again in another", async () => {
    answer = { picked: ["Meeting Cam"], scope: "conversation" };
    const photo = camera();
    expect(await photo()).toMatchObject({ camera: "Meeting Cam", scope: "conversation", file: "/9j/" });
    await photo({ pan: -30 });
    expect(asked).toHaveLength(1);
    expect(asked[0]).toMatchObject({ things: [{ thing: "camera", names: cameras, picked: "Meeting Cam" }], viewers: 1, standingAllowed: true });
    expect(shots[1]!.move.pan).toBe(-30);
    await photo({}, "c2");
    expect(asked).toHaveLength(2);
  });

  it("★ takes no picture when the person gives none, or a page names what was not shown", async () => {
    const photo = camera();
    await expect(photo()).rejects.toThrow();
    answer = { picked: ["Hidden Cam"], scope: "standing" };
    await expect(photo()).rejects.toThrow();
    expect(shots).toEqual([]);
    expect(grants.all()).toEqual([]);
  });

  it("opens the camera it names and no other", async () => {
    answer = { picked: ["Meeting Cam"], scope: "standing" };
    const photo = camera();
    await photo();
    await photo({ camera: "laptop" }).catch(() => undefined);
    expect(asked).toHaveLength(2);
    expect(shots.map((s) => s.camera)).toEqual(["Meeting Cam"]);
  });

  it("says whether windows that show a blocked folder are left alone, for the screen alone", async () => {
    const because = (more: object) => ({ why: "x", said: null, about, policy: policy(), ...more }) as never;
    const screen = [{ thing: "screen", names: null, name: null }] as const;
    for (const more of [{ closed: { places: true } }, { closed: { places: false } }, {}]) await ask().ask(call("x", {}), screen, because(more)).catch(() => undefined);
    expect(asked.map((i) => i.keepsBlocked)).toEqual([true, false, null]);
  });

  it("★ asks once for all that a piece of work needs, and gives nothing by halves", async () => {
    const wants = (["screen", "mouse", "keyboard"] as const).map((thing) => ({ thing, names: null, name: null }));
    const because = { why: "눌러 보려고", said: null, about, policy: policy() } as never;
    answer = { picked: [null, null], scope: "conversation" };
    await expect(ask().ask(call("x", {}), wants, because)).rejects.toThrow();
    expect(grants.all()).toEqual([]);
    answer = { picked: [null, null, null], scope: "conversation" };
    expect((await ask().ask(call("x", {}), wants, because)).map((g) => g.id.split("-")[0])).toEqual(["screen", "mouse", "keyboard"]);
    await ask().ask(call("x", {}), wants.slice(1), because);
    expect(asked).toHaveLength(2);
    expect(grants.of("shell", "c1", RULES)).toEqual([]);
  });

  it("★ ends by the person, by time, by the deployment and with the conversation", () => {
    const add = (thing: UseGrant["thing"], scope: UseGrant["scope"], rules: object = {}) =>
      grants.add({ thing, name: null, scope, conversation: "c1", title: "" }, { ...RULES, ...rules });
    const shell = add("shell", "standing");
    expect(shell).toMatchObject({ conversation: null, until: null });
    expect(shell.id).toMatch(/^shell-[0-9a-f]{12}$/);
    grants.withdraw(shell.id);
    add("screen", "standing", { standingDays: 1 });
    now += 86_400_000;
    expect(grants.of("screen", "c1", RULES)).toEqual([]);
    add("mouse", "standing");
    expect(grants.of("mouse", "c1", { ...RULES, standingAllowed: false })).toEqual([]);
    add("keyboard", "conversation");
    grants.over(["c1"], []);
    expect(ended).toEqual(["shell:person", "screen:expired", "mouse:deployment", "keyboard:gone"]);
  });

  it("is another person's of nobody, and a broken list opens nothing", () => {
    grants.add({ thing: "camera", name: "Meeting Cam", scope: "standing", conversation: "c1", title: "" }, RULES);
    expect(made().all()).toHaveLength(1);
    who = "s bob";
    expect(grants.all()).toEqual([]);
    who = null;
    expect(() => grants.add({ thing: "camera", name: "x", scope: "standing", conversation: "c1", title: "" }, RULES)).toThrow();
    who = "s ada";
    writeFileSync(file, readFileSync(file, "utf8").replace('"camera"', '"everything"'));
    expect(made().all()).toEqual([]);
  });

  it("★ keeps the picture on the PC when it is taken back while the picture is taken", async () => {
    answer = { picked: ["Meeting Cam"], scope: "standing" };
    whileShooting = () => void grants.withdraw(grants.all()[0]!.id);
    await expect(camera()()).rejects.toThrow();
    expect(shots).toHaveLength(1);
  });

  it("★ turns no camera on for a picture taken back or stopped while it waited for its turn", async () => {
    answer = { picked: ["Meeting Cam"], scope: "standing" };
    whileWaiting = () => void grants.withdraw(grants.all()[0]!.id);
    await expect(camera()()).rejects.toThrow();
    whileWaiting = () => void (cancelled = true);
    await expect(camera()()).rejects.toThrow();
    expect(shots).toEqual([]);
  });

  it("is ended from a conversation by its kind and name", async () => {
    for (const name of cameras) grants.add({ thing: "camera", name, scope: "standing", conversation: "c1", title: "" }, RULES);
    const h = pcUseCalls({ withdraw: (c, thing, name) => grants.withdrawIn(thing, String(c.conversation.id), name).length });
    const run = async (args: object) => JSON.parse(((await h.run(call("pc_use_withdraw", args), {} as never, {} as never)) as RelayResult).stdout!);
    expect(await run({ thing: "microphone", name: null })).toEqual({ withdrawn: 0 });
    expect(await run({ thing: "camera", name: "Laptop Cam" })).toEqual({ withdrawn: 1 });
    expect(await run({ thing: "camera", name: null })).toEqual({ withdrawn: 1 });
    await expect(run({ thing: "everything" })).rejects.toThrow();
  });

  it("says what each kind is in the window", () => {
    for (const t of THINGS) expect(Object.values(wordsOf(t)).every((w) => w.length > 0)).toBe(true);
  });
});

describe("turning", () => {
  it("★ goes the asked degrees from where the camera points, and no further than it can", () => {
    expect(turnOf({ pan: -5, tilt: 2, zoom: 50 }, PTZ, { pan: 3600, tilt: 0, zoom: 100 })).toEqual({ set: { pan: -14400, tilt: 7200, zoom: 300 }, cannot: [], atEnd: [] });
    expect(turnOf({ ...still, pan: 90 }, PTZ, { pan: 0 })).toEqual({ set: { pan: 36000 }, cannot: [], atEnd: ["pan"] });
  });

  it("★ says what a camera cannot do instead of doing nothing in silence", () => {
    expect(turnOf({ pan: 10, tilt: null, zoom: 10 }, { zoom: PTZ.zoom }, { zoom: 100 })).toEqual({ set: { zoom: 140 }, cannot: ["pan"], atEnd: [] });
    expect(turnOf({ pan: 10, tilt: null, zoom: null }, { pan: { min: 0, max: 0 } }, {})).toMatchObject({ set: {}, cannot: ["pan"] });
  });

  it("tells where it points in degrees and percent", () => {
    expect(pointsAt(PTZ, { pan: -18000, zoom: 300 })).toEqual({ pan: { at: -5, min: -10, max: 10 }, zoom: { at: 50, min: 0, max: 100 } });
  });
});

it("a camera is known by a part of its name when only one has it, and two of one make are told apart", () => {
  expect(cameraNames(["Cam", "Cam", "Other"])).toEqual(["Cam", "Cam #2", "Other"]);
  expect(oneNamed(cameras, "MEETING")).toBe("Meeting Cam");
  expect(oneNamed(cameras, "cam")).toBeNull();
});
