// boundary — nothing of a file is told or read before the opened file was judged by the closed places and the grants, and a PC
// that can hold the helper never uses it unheld or opens to it more than what was granted.
//
// Rule: PCF-I2, PCF-I4, PCF-I5, PCF-I6, PCF-I7, PCF-I10, PCF-I11, PCF-I17, PCF-I18, PCF-I19
import { createHash } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, win32 } from "node:path";
import { afterAll, afterEach, describe, expect, it, vi } from "vitest";
import { NO_POLICY } from "../src/core/pcFileArgs";
import type { Grant } from "../src/core/pcGrants";
import { type Hold, type Place, TOLD } from "../src/core/pcPlaces";
import { type BinPut, type FileHelper, HelperError, type HelperPrograms, type PcFacts } from "../src/main/pcFiles/fileHelper";
import { FOR_READING, HELD_ONLY, type NewContent, NOT_GRANTED, NOT_HELD, PcFiles, type Policy, PROTECTED, STOPPED_HELPER } from "../src/main/pcFiles/pcFiles";
import { PcLists } from "../src/main/pcFiles/pcLists";
import { deploymentLists, type Disk } from "../src/main/pcFiles/thisPc";

const HOME = "C:\\Users\\kim";
const FACTS: PcFacts = {
  home: HOME,
  homes: "C:\\Users",
  appData: [`${HOME}\\AppData\\Local`, `${HOME}\\AppData\\Roaming`, `${HOME}\\AppData\\LocalLow`],
  system: ["C:\\Windows", "C:\\Program Files", "C:\\Program Files", "C:\\Program Files (x86)", "C:\\ProgramData"],
  desktop: `${HOME}\\Desktop`,
  documents: `${HOME}\\Documents`,
  downloads: `${HOME}\\Downloads`,
  names: ["KIM-PC"],
  drives: [
    { root: "C:\\", kind: "fixed" },
    { root: "D:\\", kind: "fixed" },
    { root: "S:\\", kind: "fixed" },
    { root: "Z:\\", kind: "network" },
  ],
};

/** Files by the name they are opened by; `real` where that name leads elsewhere. */
type Files = Record<string, { text?: string; real?: string; names?: string[] | null; ids?: string[]; code?: number }>;
const FILES: Files = {
  [`${HOME}\\Desktop\\견적.txt`]: { text: "합계 100" },
  [`${HOME}\\Desktop\\링크\\평가.txt`]: { text: "비밀", real: "D:\\인사\\평가.txt" },
  [`${HOME}\\Desktop\\키.txt`]: { text: "-----BEGIN RSA PRIVATE KEY-----" },
  [`${HOME}\\Desktop\\둘.txt`]: { text: "x", names: null },
  [`${HOME}\\Desktop\\보호.docx`]: { text: "\x9b DRMONE  ..." },
  [`${HOME}\\.ssh\\id`]: { text: "x" },
  "D:\\인사\\평가.txt": { text: "비밀" },
  "D:\\옮김\\평가.txt": { text: "비밀", ids: ["v:9", "v:77"] },
};

const disk: Disk = {
  real: async (p) => (p === "D:\\사람들" ? "D:\\인사" : p === "S:\\" ? "D:\\공용" : p),
  there: async (p) => p !== "D:\\없음",
  folders: async (p) => (p === "C:\\" ? ["Users", "Windows", "일"] : ["인사", "공용"]),
  names: async (p) => (p === HOME ? ["Desktop", ".ssh", "AppData"] : ["kim", "lee"]),
};

const grant = (path: string, o: Partial<Grant> = {}): Grant => ({
  id: `g-${path}`, place: { path }, kind: "folder", subfolders: true, scope: "conversation", changes: false, conversation: "c", at: 0, until: null, ...o,
});
/** The places these tests use, opened. */
const OPEN = [`${HOME}\\Desktop`, "D:\\인사", "D:\\공용", "D:\\옮김"].map((p) => grant(p));

function setup(o: { aboveUnread?: boolean; dirs?: Record<string, { folder: boolean; ids: string[] }>; holds?: boolean; startFails?: boolean; personal?: () => Place[]; files?: Files; lists?: PcLists } = {}) {
  const starts: (Hold | null)[] = [];
  const contentOf: string[] = [];
  const files: Files = o.files ?? FILES;
  const placing: { at?: () => void; code?: number; why?: "changed" | "drive" } = {};
  const binning: { put?: BinPut } = {};
  const over = new Set<string>();
  let live = 0;
  const programs: HelperPrograms = {
    canHold: async () => o.holds ?? true,
    bin: async (path, id) => {
      if (binning.put) return binning.put;
      const at = `D:\\$Recycle.Bin\\S-1\\$R${id.replace(/\W/g, "")}`;
      files[at] = files[path]!;
      delete files[path];
      return { did: "binned", at };
    },
    unbin: async (at, _id, to) => {
      if (!files[at]) return { did: "gone" };
      if (files[to]) return { did: "stands" };
      files[to] = files[at]!;
      delete files[at];
      return { did: "back" };
    },
    facts: async () => FACTS,
    start: async (hold) => {
      starts.push(hold);
      if (o.startFails) throw new Error("no");
      const open = new Map<number, string>();
      let n = 0;
      let ended = false;
      const helper: FileHelper = {
        open: async (path, content) => {
          if (ended) throw new HelperError(null);
          if (hold?.denied.some((d) => path === d || path.startsWith(d + "\\"))) throw new HelperError(5);
          const dir = o.dirs?.[path] ?? (OPEN.some((g) => g.place.path === path) ? { folder: true, ids: [`v:${path}`] } : undefined);
          if (dir && !files[path]) {
            open.set(++n, path);
            live++;
            const at = "\\\\?\\" + path;
            return { h: n, finalPath: at, names: [at], ids: dir.ids, folder: dir.folder, size: 0, modified: 0, onlineOnly: false };
          }
          const f = files[path];
          if (!f) throw new HelperError(2);
          if (content && f.code) throw new HelperError(f.code);
          open.set(++n, path);
          live++;
          const at = "\\\\?\\" + (f.real ?? path);
          const names = f.names === undefined ? [at] : f.names;
          return { h: n, finalPath: at, names, ids: f.ids ?? ["v:1"], ...(f.ids && o.aboveUnread && hold?.readOnly.length === 1 ? { ids: f.ids.slice(0, 2), aboveUnread: true } : {}), folder: false, size: Buffer.byteLength(f.text ?? "", "latin1"), modified: 0, onlineOnly: false };
        },
        list: async () => [],
        read: async (h, offset, len) => {
          if (ended) throw new HelperError(null);
          contentOf.push(open.get(h)!);
          return Buffer.from(files[open.get(h)!]!.text ?? "", "latin1").subarray(offset, offset + len);
        },
        make: async (h, name) => {
          const beside = open.get(h)!;
          const folder = files[beside] ? win32.dirname(beside) : beside;
          if (!hold?.readWrite?.includes(folder)) throw new HelperError(5);
          const at = `${folder}\\${name}`;
          files[at] = { text: "" };
          open.set(++n, at);
          live++;
          const above = files[beside] ? (files[beside]!.ids ?? ["v:1"]).slice(1) : [`v:${folder}`];
          return { h: n, finalPath: "\\\\?\\" + at, names: ["\\\\?\\" + at], ids: ["v:new", ...above], folder: false, size: 0, modified: 0, onlineOnly: false };
        },
        write: async (h, offset, data) => {
          if (ended) throw new HelperError(null);
          const f = files[open.get(h)!]!;
          f.text = f.text!.slice(0, offset) + data.toString("latin1");
        },
        place: async (h, name, content, over) => {
          placing.at?.();
          const from = open.get(h)!;
          const to = `${win32.dirname(from)}\\${name}`;
          const sha = (p: string): string => createHash("sha256").update(files[p]!.text!, "latin1").digest("hex");
          if (placing.code) throw new HelperError(placing.code);
          if (sha(from) !== content) throw new HelperError(null);
          if (!over && files[to]) throw new HelperError(183);
          open.delete(h);
          live--;
          const text = files[from]!.text!;
          const was = over && sha(to);
          delete files[from];
          if (over && was !== over.was) return { placed: false, why: "changed" };
          files[to] = { ...files[to], text };
          return { placed: true, finalPath: "\\\\?\\" + to, size: text.length, modified: 1 };
        },
        move: async (h, into, name) => {
          const from = open.get(h)!;
          const folder = open.get(into)!;
          if (![win32.dirname(from), folder].every((f) => hold?.readWrite?.includes(f))) throw new HelperError(5);
          open.delete(h);
          live--;
          if (placing.code) throw new HelperError(placing.code);
          if (placing.why) return { moved: false, why: placing.why };
          const to = `${folder}\\${name}`;
          if (files[to]) throw new HelperError(183);
          files[to] = files[from]!;
          delete files[from];
          return { moved: true, finalPath: "\\\\?\\" + to };
        },
        close: (h) => {
          if (/~save-/.test(open.get(h) ?? "")) delete files[open.get(h)!];
          if (open.delete(h)) live--;
        },
        stop: () => void (ended = true),
        get ended() {
          return ended;
        },
      };
      return helper;
    },
  };
  const refused = vi.fn();
  let seen: Place[] = [];
  const deployment = {
    seen: (paths: readonly string[]) => o.lists?.deploymentSeen(paths) ?? seen.filter((s) => paths.includes(s.path)),
    saw: (places: readonly Place[]) => (o.lists ? o.lists.sawDeployment(places) : void (seen = [...places])),
  };
  const pc = new PcFiles({ programs, disk, personal: o.personal ?? (() => []), deployment, own: [], holds: (id) => !over.has(id), env: { ONEDRIVE: `${HOME}\\OneDrive` }, refused });
  made.push(pc);
  return { pc, binning, starts, contentOf, refused, over, placing, files, live: () => live };
}
const made: PcFiles[] = [];
afterEach(() => made.splice(0).forEach((p) => p.stop()));

const policy = (blocked: string[] = [], heldOnly = false): Policy => ({ ...NO_POLICY, blocked, heldOnly });

describe("reading a file", () => {
  it("gives what is in an open file, with its fingerprint", async () => {
    const { pc, live } = setup();
    const r = await pc.ready(`${HOME}\\Desktop\\견적.txt`, OPEN, policy());
    const bytes = Buffer.from("합계 100", "latin1");
    expect(r).toMatchObject({ path: `${HOME}\\Desktop\\견적.txt`, held: "system", looksSecret: false, sha256: createHash("sha256").update(bytes).digest("hex") });
    expect(await r.part(0)).toEqual(bytes);
    r.close();
    r.close();
    expect(live()).toBe(0);
  });

  it.each<[string, string, string[], Place[]]>([
    ["not there", `${HOME}\\Desktop\\없음.txt`, [], []],
    ["closed by the person", "D:\\인사\\평가.txt", [], [{ path: "D:\\인사" }]],
    ["closed by the person, by another name of the folder", "D:\\인사\\평가.txt", [], [{ path: "D:\\사람들" }]],
    ["in a closed folder that was moved", "D:\\옮김\\평가.txt", [], [{ path: "D:\\인사", id: "v:77" }]],
    ["reached through a link", `${HOME}\\Desktop\\링크\\평가.txt`, ["D:\\인사"], []],
    ["closed by a name pattern", "D:\\인사\\평가.txt", ["*사"], []],
    ["of more names than can be read", `${HOME}\\Desktop\\둘.txt`, [], []],
  ])("refuses one that is %s, in the same words, and reads none of it", async (_what, path, blocked, personal) => {
    const { pc, contentOf, live } = setup({ personal: () => personal });
    await expect(pc.ready(path, OPEN, policy(blocked))).rejects.toThrow(TOLD());
    expect(contentOf).toEqual([]);
    expect(live()).toBe(0);
  });

  it("says that a file is locked only of an open place", async () => {
    const locked: Files = { "D:\\인사\\a": { code: 32 }, "D:\\공용\\a": { code: 32 } };
    const { pc } = setup({ files: locked });
    await expect(pc.ready("D:\\인사\\a", OPEN, policy(["D:\\인사"]))).rejects.toThrow(TOLD());
    await expect(pc.ready("D:\\공용\\a", OPEN, policy(["D:\\인사"]))).rejects.toThrow(/잡고 있어/);
  });

  it("marks one with a key in it, and does not work round a protected one", async () => {
    const { pc } = setup();
    expect((await pc.ready(`${HOME}\\Desktop\\키.txt`, OPEN, policy())).looksSecret).toBe(true);
    await expect(pc.ready(`${HOME}\\Desktop\\보호.docx`, OPEN, policy())).rejects.toThrow(PROTECTED());
  });

  it("gives nothing more once the person has closed a folder", async () => {
    const list: Place[] = [];
    const { pc } = setup({ personal: () => [...list] });
    const r = await pc.ready(`${HOME}\\Desktop\\견적.txt`, OPEN, policy());
    list.push({ path: `${HOME}\\Desktop` });
    await expect(r.part(0)).rejects.toThrow(STOPPED_HELPER());
    await expect(pc.ready(`${HOME}\\Desktop\\견적.txt`, OPEN, policy())).rejects.toThrow(TOLD());
  });
});

describe("a folder the deployment closes", () => {
  const dir = mkdtempSync(join(tmpdir(), "pc-lists-"));
  afterAll(() => rmSync(dir, { recursive: true, force: true }));

  it.each([["system", true], ["app", false]] as const)("stays closed once it is renamed, also after the app starts again and another takes its name (held by the %s)", async (held, holds) => {
    const file = join(dir, `${held}.json`);
    const at = "D:\\공용\\인사";
    const closed = policy([at]);
    const dirs: Record<string, { folder: boolean; ids: string[] }> = { [at]: { folder: true, ids: ["v:인사", "v:0"] } };
    const files: Files = { "D:\\공용\\a.txt": { text: "x", ids: ["v:a", "v:0"] } };
    const first = setup({ holds, dirs, files, lists: new PcLists(file) });
    expect(await first.pc.ready("D:\\공용\\a.txt", OPEN, closed)).toMatchObject({ held });
    // Seen by a helper that may open that folder alone; the others are held out of it.
    if (holds) {
      expect(first.starts[0]!.readOnly).toEqual([at]);
      expect(first.starts.slice(1).every((s) => s!.denied.includes(at) && !s!.readOnly.includes(at))).toBe(true);
    }

    dirs[at] = { folder: true, ids: ["v:새", "v:0"] };
    files["D:\\공용\\인사2\\b.txt"] = { text: "비밀", ids: ["v:b", "v:인사", "v:0"] };
    files["D:\\공용\\인사3\\c.txt"] = { text: "비밀", ids: ["v:c", "v:새", "v:0"] };
    const again = setup({ holds, dirs, files, lists: new PcLists(file) });
    for (const p of ["D:\\공용\\인사2\\b.txt", "D:\\공용\\인사3\\c.txt"]) await expect(again.pc.ready(p, OPEN, closed)).rejects.toThrow(TOLD());
    expect(again.contentOf).toEqual([]);
    // Off the deployment's list, it is no longer closed.
    await expect(again.pc.ready("D:\\공용\\인사2\\b.txt", OPEN, policy())).resolves.toBeDefined();
  });
});

describe("a folder the deployment closes that this PC does not have", () => {
  it("is not named to the system as one to open", async () => {
    const { pc, starts } = setup();
    await pc.ready(`${HOME}\\Desktop\\견적.txt`, OPEN, policy(["D:\\없음"]));
    expect(starts.flatMap((s) => s!.readOnly)).not.toContain("D:\\없음");
  });
});

describe("a place named to be closed", () => {
  it("comes with the folder's own identity, and is not told apart from a closed one when it is not there", async () => {
    const { pc, contentOf } = setup({ files: { "D:\\공용\\연봉": { ids: ["v:5", "v:2"] }, "D:\\인사\\x": {} } });
    expect(await pc.place("D:\\공용\\연봉", policy())).toEqual({ path: "D:\\공용\\연봉", id: "v:5" });
    expect(await pc.place("D:\\인사\\x", policy(["D:\\인사"]))).toBeNull();
    expect(await pc.place("D:\\인사\\y", policy(["D:\\인사"]))).toBeNull();
    expect(await pc.place("Z:\\팀\\급여", policy())).toEqual({ path: "Z:\\팀\\급여" });
    expect(contentOf).toEqual([]);
  });
});

describe("how the helper is held", () => {
  const path = `${HOME}\\Desktop\\견적.txt`;

  it("is by the system where the PC can, with every closed place named", async () => {
    const { pc, starts } = setup({ personal: () => [{ path: "D:\\인사" }] });
    await pc.ready(path, OPEN, policy());
    // The first looks at the granted places and what is above them; only the second reads, and it opens what was granted.
    expect(starts).toHaveLength(2);
    expect(starts[0]!.readOnly).toEqual(["C:\\Users", "C:\\일", "D:\\공용"]);
    expect(starts[1]!.readOnly).toEqual([`${HOME}\\Desktop`, "D:\\공용", "D:\\옮김"]);
    expect(starts[1]!.denied).toEqual(expect.arrayContaining([`${HOME}\\AppData`, `${HOME}\\.ssh`, "C:\\Users\\lee", "D:\\인사"]));
  });

  it("names nothing on a drive it does not open: a network one, or a letter that stands for a folder", async () => {
    const { pc, starts } = setup({ personal: () => [{ path: "Z:\\팀" }, { path: "\\\\files\\team" }, { path: "S:\\a" }] });
    await pc.ready(path, OPEN, policy());
    expect([...starts[0]!.readOnly, ...starts[0]!.denied].filter((p) => !/^[CD]:/.test(p))).toEqual([]);
  });

  it("is refused, never left out, when the PC can and it did not start", async () => {
    const { pc, starts } = setup({ startFails: true });
    await expect(pc.ready(path, OPEN, policy())).rejects.toThrow(NOT_HELD());
    expect(starts).not.toContain(null);
  });

  it("is by the app alone where the PC cannot, unless the deployment allows only held ones", async () => {
    const { pc } = setup({ holds: false });
    expect(await pc.ready(path, OPEN, policy())).toMatchObject({ held: "app" });
    await expect(pc.ready(path, OPEN, policy([], true))).rejects.toThrow(HELD_ONLY());
  });

  it("starts nothing when a place the deployment closes cannot be told", async () => {
    const { pc, starts } = setup();
    await expect(pc.ready(path, OPEN, policy(["인사\\평가"]))).rejects.toThrow(/막을 자리를 확인하지 못해/);
    expect(starts).toEqual([]);
  });
});

describe("the deployment's entries", () => {
  it("are full paths, this PC's variables and name patterns", () => {
    expect(deploymentLists(["%OneDrive%\\급여", "*.pst", "D:/감사", "%NOPE%\\x", " "], { ONEDRIVE: "C:\\O" })).toEqual({
      deployment: [{ path: "C:\\O\\급여" }, { path: "D:\\감사" }],
      patterns: ["*.pst"],
    });
  });
});

describe("what the person did not open", () => {
  it.each([
    ["outside, and there", `${HOME}\\.ssh\\id`],
    ["outside, and not there", "D:\\없음\\a"],
    ["out of a granted folder by its path", win32.join(HOME, "Desktop") + "\\..\\.ssh\\id"],
    ["a device", "\\\\.\\C:\\a"],
    ["on a network drive", "Z:\\a.txt"],
  ])("is told in one sentence, without a look: %s", async (_what, path) => {
    const { pc, starts } = setup();
    await expect(pc.ready(path, OPEN, policy())).rejects.toThrow(NOT_GRANTED());
    await expect(pc.find({ name: null, after: null, before: null, limit: 1, in: path }, OPEN, policy(), () => false)).rejects.toThrow(NOT_GRANTED());
    expect(starts).toEqual([]);
  });

  it("is not read through a link from a granted folder", async () => {
    const { pc, contentOf } = setup();
    await expect(pc.ready(`${HOME}\\Desktop\\링크\\평가.txt`, [grant(`${HOME}\\Desktop`)], policy())).rejects.toThrow(TOLD());
    expect(contentOf).toEqual([]);
  });

  it("is another folder that took the granted one's name", async () => {
    const dirs = { "D:\\공용": { folder: true, ids: ["v:new"] } };
    const { pc } = setup({ dirs, files: { "D:\\공용\\a": { text: "x", ids: ["v:1", "v:new"] } } });
    await expect(pc.ready("D:\\공용\\a", [grant("D:\\공용", { place: { path: "D:\\공용", id: "v:old" } })], policy())).rejects.toThrow(TOLD());
    expect(await pc.ready("D:\\공용\\a", [grant("D:\\공용", { place: { path: "D:\\공용", id: "v:new" } })], policy())).toMatchObject({ grant: { id: "g-D:\\공용" } });
  });

  it("finds nothing, and starts nothing, with no grant", async () => {
    const { pc, starts } = setup();
    expect(await pc.find({ name: null, after: null, before: null, limit: 9, in: null }, [], policy(), () => false)).toMatchObject({ files: [], notLookedAt: [] });
    expect(starts).toEqual([]);
  });

  it("stops being read when its grant is over, and others go on", async () => {
    const { pc, over } = setup();
    const a = await pc.ready(`${HOME}\\Desktop\\견적.txt`, [OPEN[0]!], policy());
    const b = await pc.ready(`${HOME}\\Desktop\\견적.txt`, OPEN.slice(0, 2), policy());
    // A grant made meanwhile starts a helper of its own; the read under way goes on.
    expect((await a.part(0)).length).toBeGreaterThan(0);
    pc.stopGrant(OPEN[1]!.id);
    await expect(b.part(0)).rejects.toThrow(STOPPED_HELPER());
    expect((await a.part(0)).length).toBeGreaterThan(0);
    over.add(OPEN[0]!.id);
    await expect(a.part(0)).rejects.toThrow(STOPPED_HELPER());
  });
});

describe("a held helper that may not look above the granted folder", () => {
  // The file, the granted folder, and the folder above it, whose identity only the first look could tell.
  const dirs = { "D:\\공용\\일": { folder: true, ids: ["v:일", "v:공용"] } };
  const files: Files = { "D:\\공용\\일\\a.txt": { text: "x", ids: ["v:a", "v:일", "v:공용"] } };
  const one = [grant("D:\\공용\\일", { place: { path: "D:\\공용\\일", id: "v:일" } })];

  it("is told by what was seen when it started, so a closed folder above still closes", async () => {
    const s = setup({ aboveUnread: true, dirs, files });
    expect(await s.pc.ready("D:\\공용\\일\\a.txt", one, policy())).toMatchObject({ size: 1 });
    // Closed under another name than it has now.
    const closed = setup({ aboveUnread: true, dirs, files, personal: () => [{ path: "D:\\옛이름", id: "v:공용" }] });
    await expect(closed.pc.ready("D:\\공용\\일\\a.txt", one, policy())).rejects.toThrow(TOLD());
    expect(closed.contentOf).toEqual([]);
  });

  it("closes a file whose folders do not lead to the granted one", async () => {
    const s = setup({ aboveUnread: true, dirs, files: { "D:\\공용\\일\\a.txt": { text: "x", ids: ["v:a", "v:다른", "v:공용"] } } });
    await expect(s.pc.ready("D:\\공용\\일\\a.txt", one, policy())).rejects.toThrow(TOLD());
  });
});

describe("saving a file", () => {
  const AT = `${HOME}\\Desktop\\견적.txt`;
  const DESKTOP = `${HOME}\\Desktop`;
  const shaOf = (t: string): string => createHash("sha256").update(t, "latin1").digest("hex");
  const content = (t: string, o: Partial<NewContent> = {}): NewContent => ({
    size: t.length, sha256: shaOf(t), part: async (at) => Buffer.from(t.slice(at, at + 4), "latin1"), ...o,
  });
  const forChanges = [grant(DESKTOP, { changes: true })];
  const made = (o: Parameters<typeof setup>[0] = {}) => {
    const s = setup({ files: { [AT]: { text: "total 100" }, [`${DESKTOP}\\막음\\a.txt`]: { text: "x" } }, ...o });
    const kept: [string, string][] = [];
    const keep = async (place: string, b: Buffer): Promise<string> => `k${kept.push([place, b.toString("latin1")])}`;
    const names = (): string[] => Object.keys(s.files).map((p) => win32.basename(p));
    return { ...s, kept, keep, names };
  };

  it("puts the new content in its place after keeping what stood, and may write in that folder alone", async () => {
    const s = made();
    expect(await s.pc.save(AT, shaOf("total 100"), content("total 250"), forChanges, policy(), s.keep)).toMatchObject({ did: "saved", path: AT, kept: "k1", was: shaOf("total 100") });
    expect(s.files[AT]!.text).toBe("total 250");
    expect(s.kept).toEqual([[AT, "total 100"]]);
    expect(s.starts.filter((h) => h?.readWrite).map((h) => [h!.readWrite, h!.readOnly])).toEqual([[[DESKTOP], []]]);
    expect([s.live(), s.names()]).toEqual([0, ["견적.txt", "a.txt"]]);
  });

  it("saves one granted file, by the folder it stands in", async () => {
    const files: Files = { [AT]: { text: "a", ids: ["v:f", "v:d", "v:h"] } };
    const s = made({ files, aboveUnread: true });
    const one = grant(AT, { kind: "file", changes: true });
    expect(await s.pc.save(AT, shaOf("a"), content("b"), [one], policy(), s.keep)).toMatchObject({ did: "saved", grant: { id: one.id } });
  });

  it.each<[string, string, Grant[], string]>([
    ["granted for reading only", AT, [grant(DESKTOP)], FOR_READING()],
    ["granted nowhere", "D:\\인사\\평가.txt", forChanges, NOT_GRANTED()],
    ["closed inside a granted folder", `${DESKTOP}\\막음\\a.txt`, forChanges, TOLD()],
  ])("writes nothing in one %s", async (_what, path, grants, words) => {
    const s = made();
    const p = policy([`${DESKTOP}\\막음`]);
    await expect(s.pc.save(path, shaOf("total 100"), content("b"), grants, p, s.keep)).rejects.toThrow(words);
    await expect(s.pc.create(win32.join(win32.dirname(path), "새.txt"), content("b"), grants, p)).rejects.toThrow(words);
    expect(s.starts.some((h) => h?.readWrite)).toBe(false);
    expect(s.names()).toEqual(["견적.txt", "a.txt"]);
  });

  it("leaves what the person changed: before the save, and while it was being written", async () => {
    const s = made();
    expect(await s.pc.save(AT, shaOf("what was read"), content("b"), forChanges, policy(), s.keep)).toEqual({ did: "changed", now: shaOf("total 100") });
    expect(s.kept).toEqual([]);
    s.placing.at = () => void (s.files[AT]!.text = "typed");
    expect(await s.pc.save(AT, shaOf("total 100"), content("b"), forChanges, policy(), s.keep)).toEqual({ did: "changed", now: null });
    expect([s.files[AT]!.text, s.names(), s.live()]).toEqual(["typed", ["견적.txt", "a.txt"], 0]);
  });

  it("says that a program holds the file, and leaves nothing beside it", async () => {
    const s = made();
    s.placing.code = 32;
    expect(await s.pc.save(AT, shaOf("total 100"), content("b"), forChanges, policy(), s.keep)).toEqual({ did: "held" });
    s.files[AT]!.code = 32;
    expect(await s.pc.save(AT, shaOf("total 100"), content("b"), forChanges, policy(), s.keep)).toEqual({ did: "held" });
    expect([s.files[AT]!.text, s.names(), s.live()]).toEqual(["total 100", ["견적.txt", "a.txt"], 0]);
  });

  it("changes nothing when what stood cannot be kept, the content breaks off, or the grant ends on the way", async () => {
    const s = made();
    const save = (c: NewContent, keep = s.keep) => s.pc.save(AT, shaOf("total 100"), c, forChanges, policy(), keep);
    await expect(save(content("b"), () => Promise.reject(new Error("full")))).rejects.toThrow("full");
    await expect(save(content("long one", { part: async (at) => (at === 0 ? Buffer.from("long") : Buffer.alloc(0)) }))).rejects.toThrow();
    await expect(save(content("long one", { part: async () => (s.over.add(forChanges[0]!.id), Buffer.from("long")) }))).rejects.toThrow(STOPPED_HELPER());
    expect([s.files[AT]!.text, s.names(), s.live()]).toEqual(["total 100", ["견적.txt", "a.txt"], 0]);
  });

  it("makes a file only where none stands, and under the very name that was judged", async () => {
    const s = made();
    expect(await s.pc.create(`${DESKTOP}\\새.txt`, content("new"), forChanges, policy())).toMatchObject({ did: "made", path: `${DESKTOP}\\새.txt` });
    expect(s.files[`${DESKTOP}\\새.txt`]!.text).toBe("new");
    expect(await s.pc.create(AT, content("new"), forChanges, policy())).toEqual({ did: "stands" });
    expect(s.files[AT]!.text).toBe("total 100");
    for (const name of ["a.txt.", "a.txt ", "NUL.txt", "a.txt:b"]) await expect(s.pc.create(`${DESKTOP}\\${name}`, content("x"), forChanges, policy())).rejects.toThrow("그 이름으로는");
    await expect(s.pc.create(`${DESKTOP}\\NPKI`, content("x"), forChanges, policy())).rejects.toThrow(TOLD());
    expect([s.names(), s.live()]).toEqual([["견적.txt", "a.txt", "새.txt"], 0]);
  });
});

describe("moving a file", () => {
  const FROM = "D:\\공용\\견적.txt";
  const TO = `${HOME}\\Desktop\\견적 최종.txt`;
  const both = ["D:\\공용", `${HOME}\\Desktop`].map((p) => grant(p, { changes: true }));
  const files = (): Files => ({ [FROM]: { text: "total" }, [`${HOME}\\Desktop\\있음.txt`]: { text: "mine" } });

  it("puts it under its new name, and may write in the two folders alone", async () => {
    const s = setup({ files: files() });
    expect(await s.pc.move(FROM, TO, both, policy())).toEqual({ did: "moved", from: FROM, path: TO, grant: both[1] });
    expect(Object.keys(s.files).sort()).toEqual([TO, `${HOME}\\Desktop\\있음.txt`].sort());
    expect(s.starts.filter((h) => h?.readWrite).map((h) => [h!.readWrite, h!.readOnly])).toEqual([[["D:\\공용", `${HOME}\\Desktop`], []]]);
    expect([s.contentOf, s.live()]).toEqual([[], 0]);
  });

  it.each<[string, string, Grant[], string[], string]>([
    ["goes to a place granted for reading only", TO, [both[0]!, grant(`${HOME}\\Desktop`)], [], FOR_READING()],
    ["comes from a place granted for reading only", TO, [grant("D:\\공용"), both[1]!], [], FOR_READING()],
    ["goes where nothing is granted", "D:\\옮김\\a.txt", both, [], NOT_GRANTED()],
    ["goes to a closed folder", TO, both, [`${HOME}\\Desktop`], TOLD()],
    ["comes from a closed folder", TO, both, ["D:\\공용"], TOLD()],
    ["gets a name that is closed", `${HOME}\\Desktop\\NPKI`, both, [], TOLD()],
    ["gets a name the system would change", `${HOME}\\Desktop\\a.txt.`, both, [], "그 이름으로는"],
  ])("moves nothing that %s", async (_what, to, grants, blocked, words) => {
    const s = setup({ files: files() });
    await expect(s.pc.move(FROM, to, grants, policy(blocked))).rejects.toThrow(words);
    expect(Object.keys(s.files)).toEqual(Object.keys(files()));
    expect(s.live()).toBe(0);
  });

  it("says why it stands where it was", async () => {
    const s = setup({ files: files() });
    expect(await s.pc.move(FROM, `${HOME}\\Desktop\\있음.txt`, both, policy())).toEqual({ did: "stands" });
    for (const why of ["changed", "drive"] as const) {
      s.placing.why = why;
      expect(await s.pc.move(FROM, TO, both, policy())).toEqual({ did: why });
    }
    s.placing.code = 32;
    expect(await s.pc.move(FROM, TO, both, policy())).toEqual({ did: "held" });
    s.placing.code = 5;
    await expect(s.pc.move(FROM, TO, both, policy())).rejects.toThrow("원래 자리에 그대로");
    expect(Object.keys(s.files)).toEqual(Object.keys(files()));
    expect(s.live()).toBe(0);
  });
});

describe("deleting a file", () => {
  const DIR = "D:\\공용";
  const AT = `${DIR}\\견적.txt`;
  const changes = [grant(DIR, { changes: true })];
  const files = (): Files => ({ [AT]: { text: "total", ids: ["v:f", `v:${DIR}`] }, "D:\\인사\\평가.txt": { text: "x" } });

  it("puts it in the recycle bin by its identity, and takes back that one", async () => {
    const s = setup({ files: files() });
    const d = await s.pc.delete(AT, changes, policy());
    expect(d).toMatchObject({ did: "binned", path: AT, file: "v:f", grant: { id: changes[0]!.id } });
    expect(s.files[AT]).toBeUndefined();
    // The helper that is held is given nothing to write in: the recycle bin is reached outside it.
    expect(s.starts.some((h) => h?.readWrite)).toBe(false);
    const was = d as { at: string; file: string };
    s.files[AT] = { text: "theirs" };
    expect(await s.pc.takeBack(was, AT, changes, policy())).toEqual({ did: "stands" });
    delete s.files[AT];
    expect(await s.pc.takeBack(was, AT, changes, policy())).toMatchObject({ did: "back", path: AT });
    expect(await s.pc.takeBack(was, AT, changes, policy())).toEqual({ did: "gone" });
    expect(s.live()).toBe(0);
  });

  it.each<[string, string, Grant[], string[], string]>([
    ["granted for reading only", AT, [grant(DIR)], [], FOR_READING()],
    ["granted nowhere", "D:\\인사\\평가.txt", changes, [], NOT_GRANTED()],
    ["closed", AT, changes, [DIR], TOLD()],
    ["a folder", DIR, changes, [], "폴더는 지우지"],
  ])("deletes nothing that is %s, and takes nothing back there", async (_what, path, grants, blocked, words) => {
    const s = setup({ files: files() });
    await expect(s.pc.delete(path, grants, policy(blocked))).rejects.toThrow(words);
    if (path !== DIR) await expect(s.pc.takeBack({ at: "x", file: "v:f" }, path, grants, policy(blocked))).rejects.toThrow(words);
    expect(Object.keys(s.files)).toEqual(Object.keys(files()));
  });

  it("says why it stands", async () => {
    const s = setup({ files: files() });
    for (const did of ["no-bin", "changed", "held"] as const) {
      s.binning.put = { did };
      expect(await s.pc.delete(AT, changes, policy())).toEqual({ did });
    }
    s.binning.put = { did: "failed", code: 5 };
    await expect(s.pc.delete(AT, changes, policy())).rejects.toThrow("그대로예요");
  });

  it("never says that a file stands which was deleted for good and not written back", async () => {
    const s = setup({ files: files() });
    for (const [at, words] of [[`${AT}.~back`, `${AT}.~back`], [null, "남은 내용이 없어요"]] as const) {
      s.binning.put = { did: "lost", at };
      const e = await s.pc.delete(AT, changes, policy()).catch((x: unknown) => x as Error);
      expect(e).toBeInstanceOf(Error);
      expect((e as Error).message).toContain("아주 지웠고");
      expect((e as Error).message).toContain(words);
      expect((e as Error).message).not.toContain("그대로예요");
    }
  });
});
