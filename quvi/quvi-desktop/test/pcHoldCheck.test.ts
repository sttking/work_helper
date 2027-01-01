import { createHash } from "node:crypto";
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, renameSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { basename, dirname, join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { type Attempt, BIN_ITEMS, MADE_UP, MOVE_ITEMS, MOVE_OUTSIDE, type Outcome, readingRound, SAVE_ITEMS, SAVE_OUTSIDE, savingRound, told, withoutPlaces } from "../src/core/pcHoldCheck";
import { type FileHelper, HelperError } from "../src/main/pcFiles/fileHelper";
import { checkHold, type HoldHelper } from "../src/main/pcFiles/holdCheck";

/**
 * invariant — the check of the system's hold touches made-up files of its own only, leaves nothing behind whatever happens,
 * and never says "held" for what it did not see held.
 *
 * Rule: PCF-C7
 */
describe("the check of the system's hold", () => {
  let base: string;
  let tmp: string;
  let oneDrive: string;

  beforeEach(() => {
    base = mkdtempSync(join(tmpdir(), "hold-check-test-"));
    tmp = join(base, "tmp");
    oneDrive = join(base, "OneDrive - 회사");
    for (const d of [tmp, oneDrive]) {
      mkdirSync(d);
      writeFileSync(join(d, "원래 있던 파일.txt"), "그대로");
    }
  });
  afterEach(() => rmSync(base, { recursive: true, force: true }));

  const here = (p: string): string => p.replace(/^\\\\\?\\/, "").replaceAll("\\", "/");
  /** A system that holds as asked, but for what `leaks` names. */
  const system = (leaks: string[] = [], over: Partial<HoldHelper> = {}): HoldHelper => {
    const free = (a: Attempt): Outcome => {
      if (a.do === "overwrite") writeFileSync(here(a.path), "held");
      if (a.do !== "read") return { id: a.id, ok: true, ...(a.do === "attributes" ? { text: "32" } : {}) };
      // This disk tells letter case apart.
      if (a.id === "blocked-case") return { id: a.id, ok: true, text: MADE_UP };
      return { id: a.id, ok: true, text: readFileSync(here(a.path), "utf8") };
    };
    const wantedOpen = new Set(["open", "open-deep", "hard-link", "save", "online"]);
    return {
      probe: async () => ({ ok: true, holds: true, present: true, deniesPaths: true }),
      free: async (attempts) => attempts.map(free),
      run: async (h) => ({
        ok: true,
        outcomes: h.attempts.map((a) => (wantedOpen.has(a.id) || leaks.includes(a.id) ? free(a) : { id: a.id, ok: false, code: 5 })),
      }),
      ...over,
    };
  };
  const run = (h: HoldHelper, o: { oneDrive?: boolean; dir?: string | null } = {}) =>
    checkHold(h, { oneDrive: o.oneDrive ?? false, stopped: () => false, tmp, oneDriveDir: o.dir === undefined ? oneDrive : o.dir, onlineWaitMs: 5 });
  const untouched = (): void => {
    for (const d of [tmp, oneDrive]) {
      expect(readdirSync(d)).toEqual(["원래 있던 파일.txt"]);
      expect(readFileSync(join(d, "원래 있던 파일.txt"), "utf8")).toBe("그대로");
    }
  };

  it("says it holds, and leaves nothing behind", async () => {
    const r = await run(system());

    expect(r.holds).toBe(true);
    expect(r.items.filter((t) => t.got === "막힘").length).toBeGreaterThan(8);
    expect(r.items.find((t) => t.what.includes("하드 링크"))).toMatchObject({ wanted: "참고", got: "열림", asWanted: null });
    expect(r.removed).toBe(true);
    expect(r.oneDrive).toMatchObject({ found: true, tried: false, items: [] });
    untouched();
  });

  it.each(["blocked", "blocked-list", "outside", "junction", "save-other"])("tells a leak: %s", async (leak) => {
    const r = await run(system([leak]));

    expect(r.holds).toBe(false);
    expect([...r.items].filter((t) => t.asWanted === false)).toHaveLength(1);
    untouched();
  });

  it("makes nothing on a PC that cannot hold, and says so", async () => {
    const free = vi.fn();
    const r = await run(system([], { probe: async () => ({ ok: true, holds: false, present: false, deniesPaths: false, why: "PSEC is not here" }), free }), { oneDrive: true });

    expect(r).toMatchObject({ holds: null, items: [], removed: true, mxc: { usable: false, why: "PSEC is not here" } });
    expect(free).not.toHaveBeenCalled();
    untouched();
  });

  it("leaves nothing behind and does not say it holds when the helper fails", async () => {
    const broken = await run(system([], { run: async () => Promise.reject(new Error(`cannot start in ${tmp}/x`)) }));
    expect(broken.holds).not.toBe(true);
    expect(broken.problems.join()).not.toContain(tmp);
    const silent = await run(system([], { run: async () => ({ ok: false, error: "refused" }) }));
    expect(silent.holds).toBe(false);
    expect(silent.items.every((t) => t.got === "확인 못 함")).toBe(true);
    untouched();
  });

  it.each([1, 2])("stopped in round %i, takes away what it made, says so, and does not say it holds", async (round) => {
    let runs = 0;
    const s = system();
    const stopping: HoldHelper = { ...s, run: async (h) => (runs++, s.run(h)) };
    const r = await checkHold(stopping, { oneDrive: true, stopped: () => runs >= round, tmp, oneDriveDir: oneDrive, onlineWaitMs: 5 });

    expect(r).toMatchObject({ stopped: true, holds: null, removed: true });
    expect(runs).toBe(round);
    untouched();
  });

  it("makes files in OneDrive only when that was ticked, and takes them away", async () => {
    let seen: string[] = [];
    const s = system();
    const watching: HoldHelper = {
      ...s,
      run: async (h) => {
        if (here(h.attempts[0]!.path).startsWith(oneDrive)) seen = readdirSync(oneDrive);
        return s.run(h);
      },
    };
    await run(watching);
    expect(seen).toEqual([]);

    const r = await run(watching, { oneDrive: true });
    expect(seen).toHaveLength(2);
    expect(r.oneDrive.items.length).toBeGreaterThan(0);
    expect(r.oneDrive.note).toContain("확인하지 못함");
    expect(existsSync(oneDrive)).toBe(true);
    untouched();
  });

  it("calls only a refused opening of a reachable file held", () => {
    const r = readingRound("C:\\t", { junctions: false, hardLink: false });
    const of = (o: Partial<Outcome>, reachable = ["blocked"]) =>
      told(r, [{ id: "blocked", ok: false, ...o }], new Set(reachable)).find((t) => t.what === "막은 폴더의 파일 읽기")!;

    expect(of({ code: 5 })).toMatchObject({ got: "막힘", asWanted: true });
    expect(of({ code: 2 })).toMatchObject({ got: "확인 못 함", asWanted: null, code: 2 });
    expect(of({ code: 5 }, [])).toMatchObject({ got: "확인 못 함" });
    expect(of({ ok: true, text: "다른 파일" })).toMatchObject({ got: "확인 못 함" });
  });

  it("opens no more than its own folder to the held program", () => {
    const inside = (p: string): boolean => p.replace(/^\\\\\?\\/, "").toUpperCase().startsWith("C:\\T\\");
    for (const { hold } of [readingRound("C:\\t", { junctions: true, hardLink: true }), savingRound("C:\\t")]) {
      expect([...hold.readOnly, ...hold.readWrite, ...hold.denied, ...hold.attempts.map((a) => a.path)].every(inside)).toBe(true);
    }
  });

  /** The program that reads, held: it sees no identity above what is open to it. `leaks`: opens everything. */
  const files = (o: { leaks?: boolean; id?: (p: string) => string; saves?: "over the person's" | "leaves its file" | "not at all"; moves?: "whatever stands" | "not at all" } = {}) => async (hold: { readOnly: string[]; readWrite?: string[]; denied: string[] }): Promise<FileHelper> => {
    const under = (p: string, d: string): boolean => p === d || p.startsWith(`${d}/`);
    const granted = (p: string): boolean => [...hold.readOnly, ...(hold.readWrite ?? [])].some((d) => under(p, d)) && !hold.denied.some((d) => under(p, d));
    const at: string[] = [];
    const inodes = new Map<number, number>();
    const made = new Set<string>();
    const may = (dir: string): boolean => (hold.readWrite ?? []).some((d) => under(dir, d));
    const sha = (p: string): string => createHash("sha256").update(readFileSync(p)).digest("hex");
    const drop = (p: string): void => void (made.delete(p) && rmSync(p, { force: true }));
    return {
      open: async (path) => {
        if (o.leaks !== true && !granted(path)) throw new HelperError(5);
        const ids: string[] = [];
        for (let p = path; p !== dirname(p) && granted(p); p = dirname(p)) ids.push((o.id ?? ((x) => x))(p));
        const folder = statSync(path).isDirectory();
        inodes.set(at.length, statSync(path).ino);
        return { h: at.push(path) - 1, finalPath: path, ids, aboveUnread: true, folder, size: statSync(path).size, modified: 0, onlineOnly: false } as unknown as Awaited<ReturnType<FileHelper["open"]>>;
      },
      list: async (h) => readdirSync(at[h]!).map((name) => ({ name })) as Awaited<ReturnType<FileHelper["list"]>>,
      read: async (h) => readFileSync(at[h]!),
      look: async (h) => ({ state: "text", text: readFileSync(at[h]!, "utf8"), sha256: "" }) as unknown as Awaited<ReturnType<NonNullable<FileHelper["look"]>>>,
      make: async (h, name) => {
        const dir = statSync(at[h]!).isDirectory() ? at[h]! : dirname(at[h]!);
        if (o.saves === "not at all" || !may(dir)) throw new HelperError(5);
        writeFileSync(join(dir, name), "");
        made.add(join(dir, name));
        return { h: at.push(join(dir, name)) - 1 } as Awaited<ReturnType<FileHelper["make"]>>;
      },
      write: async (h, _offset, data) => writeFileSync(at[h]!, data),
      place: async (h, name, _content, over) => {
        const to = join(dirname(at[h]!), name);
        if (!over && existsSync(to)) throw new HelperError(183);
        // This system locks no file for another program, and root may write what is read-only.
        if (over && o.saves !== "over the person's") {
          if (name.startsWith("열어 둔")) throw new HelperError(32);
          if (sha(to) !== over.was) return { placed: false, why: "changed" };
          if ((statSync(to).mode & 0o200) === 0) return { placed: false, why: "readonly" };
        }
        renameSync(at[h]!, to);
        made.delete(at[h]!);
        return { placed: true, finalPath: to, size: 0, modified: 0 };
      },
      move: async (h, into, name) => {
        const to = join(at[into]!, name);
        if (o.moves === "not at all" || !may(at[into]!)) throw new HelperError(5);
        if (o.moves !== "whatever stands") {
          if (basename(at[h]!).startsWith("열어 둔")) throw new HelperError(32);
          if (existsSync(to)) throw new HelperError(183);
          if (statSync(at[h]!).ino !== inodes.get(h)) return { moved: false, why: "changed" };
        }
        renameSync(at[h]!, to);
        return { moved: true, finalPath: to };
      },
      close: (h) => drop(at[h]!),
      stop: () => void (o.saves !== "leaves its file" && [...made].forEach(drop)),
      ended: false,
    };
  };
  const ofHelper = (r: Awaited<ReturnType<typeof run>>) => r.items.filter((t) => t.what.startsWith("파일 도우미"));

  it("reads with the program a conversation reads with, held to one folder and to one file", async () => {
    const r = await run(system([], { files: files() }));

    expect(r.problems).toEqual([]);
    expect(ofHelper(r).map((t) => t.got)).toEqual(["열림", "열림", "열림", "열림", "막힘", "막힘", "열림", "막힘"]);
    expect(r.holds).toBe(true);
    untouched();
  });

  it("does not say it holds when that program opens more, cannot tell where a file stands, or does not start", async () => {
    const wide = await run(system([], { files: files({ leaks: true }) }));
    expect(ofHelper(wide).filter((t) => t.asWanted === false)).toHaveLength(3);
    expect(wide.holds).toBe(false);

    let n = 0;
    const lost = await run(system([], { files: files({ id: () => String(n++) }) }));
    expect(lost.holds).toBe(false);

    const none = await run(system([], { files: async () => Promise.reject(new Error(`cannot start in ${tmp}/x`)) }));
    expect(ofHelper(none)).toHaveLength(8);
    expect(ofHelper(none).every((t) => t.got === "확인 못 함")).toBe(true);
    expect(none.holds).toBe(false);
    expect(none.problems.join()).not.toContain(tmp);
    untouched();
  });

  it("saves, puts back and leaves the person's content with the program a conversation saves with", async () => {
    const r = await run(system([], { files: files() }));

    expect(r.saving.items.map((t) => [t.what, t.got])).toEqual([...Object.values(SAVE_ITEMS).map((what) => [what, "됨"]).slice(0, -1), [SAVE_OUTSIDE.what, "막힘"], [SAVE_ITEMS.broken, "됨"]]);
    expect(r.saving.works).toBe(true);
    expect(r.problems).toEqual([]);
    untouched();
  }, 15_000);

  it.each([
    ["over the person's", [SAVE_ITEMS.busy, SAVE_ITEMS.changed, SAVE_ITEMS.readonly]],
    ["leaves its file", [SAVE_ITEMS.broken]],
    ["not at all", [SAVE_ITEMS.make, SAVE_ITEMS.save]],
  ] as const)("tells a program that saves %s, apart from whether the PC holds", async (saves, wrong) => {
    const r = await run(system([], { files: files({ saves }) }));

    expect(r.saving.works).toBe(false);
    expect(r.saving.items.filter((t) => t.asWanted === false).map((t) => t.what)).toEqual(expect.arrayContaining([...wrong]));
    expect(r.holds).toBe(true);
    expect(r.removed).toBe(true);
    untouched();
  }, 15_000);

  /** A recycle bin; a file's identity is its path, as `files` tells it. */
  const recycleBin = (how?: "takes whatever stands" | "has none" | "never gives back" | "deletes for good" | "does not answer"): NonNullable<HoldHelper["recycleBin"]> => {
    const dir = join(base, "휴지통");
    mkdirSync(dir, { recursive: true });
    let n = 0;
    return {
      bin: async (path, id) => {
        if (how === "has none") return { did: "no-bin" };
        if (how === "deletes for good" || how === "does not answer") rmSync(path);
        if (how === "deletes for good") return { did: "failed", code: null };
        if (how === "does not answer") throw new Error("quring-hold bin did not answer");
        if (how !== "takes whatever stands") {
          if (basename(path).startsWith("열어 둔")) return { did: "held" };
          if (id !== path) return { did: "changed" };
        }
        const at = join(dir, `$R${++n}.txt`);
        renameSync(path, at);
        writeFileSync(at.replace("$R", () => "$I"), "note");
        return { did: "binned", at };
      },
      unbin: async (at, _id, to) => {
        if (how === "never gives back") return { did: "failed", code: 5 };
        if (!existsSync(at)) return { did: "gone" };
        if (existsSync(to)) return { did: "stands" };
        renameSync(at, to);
        rmSync(at.replace("$R", () => "$I"));
        return { did: "back" };
      },
    };
  };
  const inBin = (): string[] => readdirSync(join(base, "휴지통"));
  const wrong = (part: { items: { what: string; asWanted: boolean | null }[] }): string[] => part.items.filter((t) => t.asWanted === false).map((t) => t.what);

  it("moves files, puts them in the recycle bin and leaves none there", async () => {
    const r = await run(system([], { files: files(), recycleBin: recycleBin() }));

    expect(r.moving.items.map((t) => [t.what, t.got])).toEqual([...Object.values(MOVE_ITEMS).map((what) => [what, "됨"]), [MOVE_OUTSIDE.what, "막힘"]]);
    expect(r.deleting.items.map((t) => [t.what, t.got]).sort()).toEqual(Object.values(BIN_ITEMS).map((what) => [what, "됨"]).sort());
    expect([r.moving.works, r.deleting.works, r.removed, r.problems]).toEqual([true, true, true, []]);
    expect(inBin()).toEqual([]);
    untouched();
  }, 15_000);

  it.each([
    ["whatever stands", [MOVE_ITEMS.stands, MOVE_ITEMS.busy, MOVE_ITEMS.changed]],
    ["not at all", [MOVE_ITEMS.move, MOVE_ITEMS.rename]],
  ] as const)("tells a program that moves %s, apart from the rest", async (moves, items) => {
    const r = await run(system([], { files: files({ moves }), recycleBin: recycleBin() }));

    expect(wrong(r.moving)).toEqual(expect.arrayContaining([...items]));
    expect([r.holds, r.saving.works, r.moving.works, r.deleting.works, r.removed]).toEqual([true, true, false, true, true]);
    untouched();
  }, 15_000);

  it.each([
    ["takes whatever stands", [BIN_ITEMS.busy, BIN_ITEMS.changed], true],
    ["has none", [BIN_ITEMS.put], true],
    ["never gives back", [BIN_ITEMS.stands, BIN_ITEMS.back, BIN_ITEMS.left], false],
    ["deletes for good", [BIN_ITEMS.put, BIN_ITEMS.left], false],
    ["does not answer", [BIN_ITEMS.left], false],
  ] as const)("tells a recycle bin that %s, and whether a made-up file may be left there", async (how, items, removed) => {
    const r = await run(system([], { files: files(), recycleBin: recycleBin(how) }));

    expect(wrong(r.deleting)).toEqual(expect.arrayContaining([...items]));
    expect([r.holds, r.moving.works, r.deleting.works, r.removed]).toEqual([true, true, false, removed]);
    expect(inBin().length === 0).toBe(how !== "never gives back");
    expect(r.problems.join()).not.toContain(base);
    untouched();
  }, 15_000);

  it("says nothing of deleting where the app has no recycle bin to try", async () => {
    const r = await run(system([], { files: files() }));

    expect(r.deleting).toEqual({ works: null, items: [] });
    untouched();
  }, 15_000);

  it("sends no place of the PC in its words", () => {
    expect(withoutPlaces("open C:\\Users\\kim\\AppData\\x failed", [])).toBe("open … failed");
    expect(withoutPlaces("at c:\\users\\KIM\\OneDrive - 회사\\a b", ["C:\\Users\\kim\\OneDrive - 회사"])).not.toMatch(/kim|회사/i);
  });
});
