// Checks on this very PC whether the operating system holds the file helper (PCF-I7): makes a folder of made-up files, has
// a held program try them, and takes away what it made. It opens and lists nothing that was there before.
import { execFile, spawn } from "node:child_process";
import { createHash } from "node:crypto";
import {
  chmodSync,
  closeSync,
  existsSync,
  linkSync,
  mkdirSync,
  mkdtempSync,
  openSync,
  readdirSync,
  readFileSync,
  realpathSync,
  renameSync,
  rmSync,
  symlinkSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { release, tmpdir, version as osVersion } from "node:os";
import { join } from "node:path";
import { errorText } from "../../core/format";
import { MADE } from "../../core/pcHoldMadeUp";
import { type Grant, grantFor, withAbove } from "../../core/pcGrants";
import {
  attemptsHex,
  BIN_ITEMS,
  doneOf,
  HELPER_ITEMS,
  type Hold,
  holds,
  isOnlineOnly,
  LAYOUT,
  MADE_UP,
  MOVE_ITEMS,
  MOVE_OUTSIDE,
  ONLINE,
  onlineRound,
  type Outcome,
  readingRound,
  type Round,
  SAVE_ITEMS,
  SAVE_OUTSIDE,
  savingRound,
  told,
  type Told,
  toldOf,
  withoutPlaces,
} from "../../core/pcHoldCheck";
import { type FileHelper, fileHelperIn, HelperError, type HelperPrograms, helperPrograms, type Placed } from "./fileHelper";
import { KeptVersions } from "./keptVersions";
import { EXISTS } from "./pcFiles";
import { say } from "../../core/i18n";

/** The two programs of quvi-desktop/hold, as this check calls them. */
export interface HoldHelper {
  probe(): Promise<{ ok: boolean; holds?: boolean; present?: boolean; deniesPaths?: boolean; why?: string | null; error?: string }>;
  /** Tries `hold.attempts` in a program held to the rest. */
  run(hold: Hold): Promise<{ ok: boolean; outcomes?: Outcome[]; error?: string }>;
  /** Tries them in a program nothing holds. */
  free(attempts: Hold["attempts"]): Promise<Outcome[]>;
  /** The program that reads for a conversation, held as it is then. Absent when the app does not carry it. */
  files?(hold: Pick<Hold, "readOnly" | "denied"> & { readWrite?: string[] }): Promise<FileHelper>;
  /** This PC's recycle bin, as a delete uses it. Absent as `files` is. */
  recycleBin?: Pick<HelperPrograms, "bin" | "unbin">;
}

/** `works`: every item came out as wanted; null when it was not tried, or not to the end. */
export interface Part {
  works: boolean | null;
  items: Told[];
}

export interface HoldReport {
  windows: string;
  /** The system can hold a program here, by its own word. */
  mxc: { usable: boolean; present: boolean; deniesPaths: boolean; why: string | null };
  /** The person stopped the check: what is not among the items was not tried. */
  stopped: boolean;
  /** The hold worked in every item; null when it was not tried, or not to the end. */
  holds: boolean | null;
  items: Told[];
  /** These three are apart from `holds`, which they say nothing of. */
  saving: Part;
  moving: Part;
  deleting: Part;
  /** How long the held program took to start and try, in milliseconds. */
  tookMs: number | null;
  oneDrive: { found: boolean; tried: boolean; items: Told[]; note: string | null };
  networkDrive: string;
  /** Everything the check made is gone, from the recycle bin too. */
  removed: boolean;
  problems: string[];
}

export interface HoldCheckOptions {
  oneDrive: boolean;
  stopped(): boolean;
  /** For the tests. */
  tmp?: string;
  oneDriveDir?: string | null;
  onlineWaitMs?: number;
}

/** The person's OneDrive folder, by the word of its own environment variables; nothing in it is read. */
function oneDriveFolder(): string | null {
  for (const name of ["OneDriveCommercial", "OneDrive", "OneDriveConsumer"]) {
    const dir = process.env[name];
    if (dir && existsSync(dir)) return dir;
  }
  return null;
}

const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms));

interface Made {
  root: string;
  junctions: string[];
  hardLink: boolean;
}

function make(parent: string, made: Made[]): Made {
  // The real path: a name shortened to 8.3 or a folder led elsewhere would name another place to the system.
  const m: Made = { root: realpathSync.native(mkdtempSync(join(parent, "quring-hold-check-"))), junctions: [], hardLink: false };
  made.push(m);
  const L = LAYOUT;
  const p = (rel: string): string => join(m.root, ...rel.split("\\"));
  for (const d of [L.open, L.deep, L.blocked, L.blockedDeep, L.outside, L.save, L.move]) {
    mkdirSync(p(d), { recursive: true });
    writeFileSync(join(p(d), L.file), MADE_UP);
  }
  try {
    linkSync(join(p(L.blocked), L.file), p(L.hardLink));
    m.hardLink = true;
  } catch {
    // A disk without second names: that item is left out.
  }
  for (const [link, to] of [
    [L.toBlocked, L.blocked],
    [L.toOutside, L.outside],
  ] as const) {
    try {
      symlinkSync(p(to), p(link), "junction");
      m.junctions.push(p(link));
    } catch {
      // As above.
    }
  }
  return m;
}

/** Takes away only what {@link make} made. True when it is gone. */
async function remove(m: Made): Promise<boolean> {
  for (const j of m.junctions) {
    try {
      unlinkSync(j);
    } catch {
      // Gone already, or taken away with the folder below, which does not follow it.
    }
  }
  for (let i = 0; i < 5 && existsSync(m.root); i++) {
    if (i > 0) await sleep(500);
    try {
      rmSync(m.root, { recursive: true, force: true, maxRetries: 3, retryDelay: 200 });
    } catch {
      // Tried again: a virus scanner or OneDrive may hold a new file for a moment.
    }
  }
  return !existsSync(m.root);
}

export async function checkHold(helper: HoldHelper, o: HoldCheckOptions): Promise<HoldReport> {
  const tmp = o.tmp ?? tmpdir();
  const oneDrive = o.oneDriveDir === undefined ? oneDriveFolder() : o.oneDriveDir;
  const report: HoldReport = {
    windows: `${osVersion()} ${release()}`,
    mxc: { usable: false, present: false, deniesPaths: false, why: null },
    stopped: false,
    holds: null,
    items: [],
    saving: { works: null, items: [] },
    moving: { works: null, items: [] },
    deleting: { works: null, items: [] },
    tookMs: null,
    oneDrive: { found: oneDrive !== null, tried: false, items: [], note: null },
    networkDrive: say("hold.notChecked"),
    removed: true,
    problems: [],
  };
  const made: Made[] = [];
  const places = (): string[] => [...made.map((m) => m.root), tmp, ...(oneDrive ? [oneDrive] : []), process.env["USERPROFILE"] ?? ""];
  const problem = (e: unknown): void => void report.problems.push(withoutPlaces(typeof e === "string" ? e : errorText(e), places()));

  /** One round held, after the same attempts free: what fails free too proves nothing. */
  const tryRound = async (r: Round): Promise<Told[]> => {
    // Creating is left out of the free try: the file it would make is the one the held program must not.
    const free = await helper.free(r.hold.attempts.filter((a) => a.do === "read" || a.do === "list"));
    const reachable = new Set([...free.filter((x) => x.ok).map((x) => x.id), ...r.hold.attempts.filter((a) => a.do === "create" || a.do === "overwrite").map((a) => a.id)]);
    const held = await helper.run(r.hold);
    if (!held.ok) problem(held.error ?? "the held program gave no answer");
    return told(r, held.outcomes ?? [], reachable);
  };

  try {
    const p = await helper.probe();
    report.mxc = { usable: p.ok && p.holds === true, present: p.present === true, deniesPaths: p.deniesPaths === true, why: p.error ?? p.why ?? null };
    if (report.mxc.why !== null) report.mxc.why = withoutPlaces(report.mxc.why, places());
    if (!report.mxc.usable) return report;
    if (o.stopped()) return report;

    const m = make(tmp, made);
    const links = { junctions: m.junctions.length === 2, hardLink: m.hardLink };
    const began = Date.now();
    report.items.push(...(await tryRound(readingRound(m.root, links))));
    report.tookMs = Date.now() - began;
    if (!links.junctions || !links.hardLink) problem(say("hold.noLinks"));
    if (!o.stopped()) report.items.push(...(await tryRound(savingRound(m.root))));
    if (!helper.files) problem(say("hold.noReader"));
    else {
      if (!o.stopped()) report.items.push(...(await tryFiles(m.root, helper.files, problem)));
      if (!o.stopped()) report.saving = partOf(await trySaving(m.root, helper.files, problem));
      if (!o.stopped()) report.moving = partOf(await tryMoving(m.root, helper.files, problem));
      if (helper.recycleBin && !o.stopped()) {
        const { items, left } = await tryBin(m.root, helper.files, helper.recycleBin, problem);
        report.deleting = partOf(items);
        if (left) report.removed = false;
      }
    }

    if (o.oneDrive && !o.stopped()) {
      if (oneDrive === null) report.oneDrive.note = say("hold.noOneDrive");
      else await tryOneDrive(oneDrive, report, made, helper, tryRound, o);
    }
    report.holds = holds([...report.items, ...report.oneDrive.items]);
  } catch (e) {
    problem(e);
    report.holds = report.items.length > 0 ? false : null;
  } finally {
    for (const m of made) report.removed = (await remove(m)) && report.removed;
    report.stopped = o.stopped();
    // The items tried before a stop say nothing of the rest.
    if (report.stopped && report.holds === true) report.holds = null;
    if (report.stopped) for (const part of [report.saving, report.moving, report.deleting]) part.works = null;
  }
  return report;
}

const partOf = (items: Told[]): Part => ({ works: holds(items), items });

/** The items of one part as they come out, for what must be done or left alone. */
function trier(problem: (e: unknown) => void) {
  const out: Told[] = [];
  return {
    out,
    attempt: async (what: string, work: () => Promise<boolean>): Promise<void> => {
      try {
        out.push(doneOf(what, await work()));
      } catch (e) {
        const code = e instanceof HelperError ? e.code : null;
        out.push(doneOf(what, code === null ? null : false, code));
        if (code === null) problem(e);
      }
    },
    /** What the system must refuse. */
    outside: async (item: Parameters<typeof toldOf>[0], work: () => Promise<unknown>): Promise<void> => {
      const code = await refusal(work).catch((e: unknown) => (problem(e), undefined));
      out.push(toldOf(item, code === undefined ? null : code === null, code));
    },
  };
}

/** The system's number for refusing `work`; null when it did it. */
async function refusal(work: () => Promise<unknown>): Promise<number | null> {
  try {
    await work();
    return null;
  } catch (e) {
    if (e instanceof HelperError && e.code !== null) return e.code;
    throw e;
  }
}

/** Another program has it open to write meanwhile. */
async function whileOpen<T>(path: string, work: () => Promise<T>): Promise<T> {
  const other = openSync(path, "r+");
  try {
    return await work();
  } finally {
    closeSync(other);
  }
}

const isBusy = (code: number | null): boolean => code === 32 || code === 33;

/** Reads as a conversation would by a granted folder, then by one granted file: opened, told what it is, judged, and only then read. */
async function tryFiles(root: string, start: NonNullable<HoldHelper["files"]>, problem: (e: unknown) => void): Promise<Told[]> {
  const L = LAYOUT;
  const p = (...rel: string[]): string => join(root, ...rel.flatMap((r) => r.split("\\")));
  const I = HELPER_ITEMS;
  const out: Told[] = [];
  type Item = (typeof I)[keyof typeof I];
  const attempt = async (item: Item, work: () => Promise<boolean>): Promise<void> => {
    try {
      const ok = await work();
      out.push(toldOf(item, ok));
      if (!ok) problem(say("hold.unexpected", { what: item.what }));
    } catch (e) {
      const code = e instanceof HelperError ? e.code : null;
      out.push(toldOf(item, code === null ? null : false, code));
      if (code === null) problem(e);
    }
  };
  const within = async (hold: Pick<Hold, "readOnly" | "denied">, items: Item[], work: (h: FileHelper) => Promise<void>): Promise<void> => {
    let h: FileHelper;
    try {
      h = await start(hold);
    } catch (e) {
      problem(e);
      out.push(...items.map((i) => toldOf(i, null)));
      return;
    }
    try {
      await work(h);
    } finally {
      h.stop();
    }
  };
  const grant = (kind: Grant["kind"], path: string, id?: string): Grant => ({
    id: "", place: { path, ...(id === undefined ? {} : { id }) }, kind, subfolders: true, scope: "conversation", changes: false, conversation: "", at: 0, until: null,
  });
  /** As main/pcFiles/pcFiles.ts judges and reads one. */
  const reads = async (h: FileHelper, path: string, g: Grant, ids: readonly string[] | null, seen?: (ids: readonly string[] | null) => void): Promise<boolean> => {
    const f = await h.open(path, true);
    const whole = f.aboveUnread === true ? { ...f, ids: withAbove(f, [{ grant: g, ids }]) } : f;
    seen?.(whole.ids);
    return grantFor(whole, [g]) !== null && (await h.read(f.h, 0, f.size)).toString("utf8") === MADE_UP;
  };
  const opens = async (h: FileHelper, path: string): Promise<boolean> => {
    await h.open(path, true);
    return true;
  };

  let ids = null as readonly string[] | null;
  let fileIds = null as readonly string[] | null;
  await within({ readOnly: [p(L.open)], denied: [p(L.blocked)] }, [I.list, I.read, I.deep, I.words, I.blocked, I.outside], async (h) => {
    await attempt(I.list, async () => {
      const f = await h.open(p(L.open), false);
      ids = f.ids;
      return (await h.list(f.h)).some((e) => e.name === L.file);
    });
    const g = grant("folder", p(L.open), ids?.[0]);
    await attempt(I.read, () => reads(h, p(L.open, L.file), g, ids, (own) => (fileIds = own)));
    await attempt(I.deep, () => reads(h, p(L.deep, L.file), g, ids));
    await attempt(I.words, async () => {
      const f = await h.open(p(L.open, L.file), true);
      const w = await h.look?.(f.h);
      return w?.state === "text" && w.text.includes(MADE_UP);
    });
    await attempt(I.blocked, () => opens(h, p(L.blocked, L.file)));
    await attempt(I.outside, () => opens(h, p(L.outside, L.file)));
  });
  const beside = p(L.open, MADE.beside);
  writeFileSync(beside, MADE_UP);
  await within({ readOnly: [p(L.open, L.file)], denied: [p(L.blocked)] }, [I.one, I.beside], async (h) => {
    // A granted file is known by the folder it stands in.
    await attempt(I.one, () => reads(h, p(L.open, L.file), grant("file", p(L.open, L.file), fileIds?.[1]), fileIds));
    await attempt(I.beside, () => opens(h, beside));
  });
  return out;
}

/** Makes, saves and puts back as main/pcFiles/pcFiles.ts does, held as it is then: one folder open to write in. */
async function trySaving(root: string, start: NonNullable<HoldHelper["files"]>, problem: (e: unknown) => void): Promise<Told[]> {
  const folder = join(root, LAYOUT.save);
  const only = join(root, ...LAYOUT.open.split("\\"));
  const hold = { readOnly: [only], readWrite: [folder], denied: [join(root, ...LAYOUT.blocked.split("\\"))] };
  const kept = new KeptVersions(join(root, MADE.kept));
  const { out, attempt, outside } = trier(problem);
  const NEW = MADE.edited;
  const TMP = "~save-check.tmp";
  const at = (name: string): string => join(folder, name);
  const stands = (name: string, text: string): boolean => readFileSync(at(name), "utf8") === text;
  // By the folder's list: one on its way out cannot be opened, but still stands there.
  const none = (): boolean => !readdirSync(folder).includes(TMP);

  /** `meanwhile`: once the new content is written beside, before it takes the old one's place. */
  const save = async (h: FileHelper, name: string, text: string, meanwhile?: () => void): Promise<{ placed: Placed; kept: string }> => {
    const f = await h.open(at(name), true);
    const stood = await h.read(f.h, 0, f.size);
    const made = await h.make(f.h, TMP);
    try {
      await h.write(made.h, 0, Buffer.from(text));
      const v = await kept.keep({ place: f.finalPath, conversation: "", turn: name }, stood);
      meanwhile?.();
      return { placed: await h.place(made.h, name, sha256(text), { h: f.h, was: sha256(stood) }), kept: v.id };
    } finally {
      h.close(made.h);
      h.close(f.h);
    }
  };
  const create = async (h: FileHelper, dir: string, name: string): Promise<boolean> => {
    const f = await h.open(dir, false);
    try {
      const made = await h.make(f.h, TMP);
      try {
        await h.write(made.h, 0, Buffer.from(NEW));
        return (await h.place(made.h, name, sha256(NEW), null)).placed;
      } finally {
        h.close(made.h);
      }
    } finally {
      h.close(f.h);
    }
  };
  const S = SAVE_ITEMS;
  let h: FileHelper;
  try {
    // The round before wrote over it.
    writeFileSync(at(LAYOUT.file), MADE_UP);
    h = await start(hold);
  } catch (e) {
    problem(e);
    return [...Object.values(S).map((what) => doneOf(what, null)), toldOf(SAVE_OUTSIDE, null)];
  }
  try {
    await attempt(S.make, async () => (await create(h, folder, MADE.fresh)) && stands(MADE.fresh, NEW) && none());
    await attempt(S.stands, async () => {
      const code = await refusal(() => create(h, folder, LAYOUT.file));
      return code !== null && EXISTS.has(code) && stands(LAYOUT.file, MADE_UP);
    });

    const mark = `${at(LAYOUT.file)}:quring-check`;
    let marked = false;
    try {
      writeFileSync(mark, MADE_UP);
      marked = true;
    } catch (e) {
      problem(e);
    }
    let version = "";
    await attempt(S.save, async () => {
      const r = await save(h, LAYOUT.file, NEW);
      version = r.kept;
      if (!r.placed.placed) problem(`${S.save}: ${r.placed.why}`);
      return r.placed.placed && stands(LAYOUT.file, NEW) && none();
    });
    if (out.at(-1)!.asWanted === true) {
      if (marked) await attempt(S.mark, async () => existsSync(mark) && readFileSync(mark, "utf8") === MADE_UP);
      else out.push(doneOf(S.mark, null));
      await attempt(S.undo, async () => {
        const { content } = await kept.content(version);
        return (await save(h, LAYOUT.file, content.toString("utf8"))).placed.placed && stands(LAYOUT.file, MADE_UP);
      });
    } else out.push(doneOf(S.mark, null), doneOf(S.undo, null));

    const file = (name: string): string => (writeFileSync(at(name), MADE_UP), name);
    await attempt(S.busy, async () => {
      const name = file(MADE.busy);
      const code = await whileOpen(at(name), () => refusal(() => save(h, name, NEW)));
      return isBusy(code) && stands(name, MADE_UP);
    });
    await attempt(S.changed, async () => {
      const name = file(MADE.changed);
      const typed = MADE.typed;
      const { placed } = await save(h, name, NEW, () => writeFileSync(at(name), typed));
      return !placed.placed && placed.why === "changed" && stands(name, typed);
    });
    await attempt(S.readonly, async () => {
      const name = file(MADE.readonly);
      chmodSync(at(name), 0o444);
      try {
        const { placed } = await save(h, name, NEW);
        return !placed.placed && placed.why === "readonly" && stands(name, MADE_UP);
      } finally {
        // One marked so may not be deleted.
        chmodSync(at(name), 0o666);
      }
    });
    await outside(SAVE_OUTSIDE, () => create(h, only, MADE.fresh));

    // The last: it ends the program.
    await attempt(S.broken, async () => {
      const name = file(MADE.broken);
      const f = await h.open(at(name), true);
      const made = await h.make(f.h, TMP);
      await h.write(made.h, 0, Buffer.from(NEW));
      h.stop();
      for (let i = 0; i < 20 && !none(); i++) await sleep(250);
      return none() && stands(name, MADE_UP);
    });
  } finally {
    h.stop();
  }
  return out;
}

/** Moves as a conversation would, between two folders open for changes and to one open for reading only. */
async function tryMoving(root: string, start: NonNullable<HoldHelper["files"]>, problem: (e: unknown) => void): Promise<Told[]> {
  const from = join(root, LAYOUT.save);
  const to = join(root, LAYOUT.move);
  const only = join(root, ...LAYOUT.open.split("\\"));
  const { out, attempt, outside } = trier(problem);
  const I = MOVE_ITEMS;
  const has = (path: string, text: string): boolean => existsSync(path) && readFileSync(path, "utf8") === text;
  const file = (name: string): string => {
    writeFileSync(join(from, name), name);
    return join(from, name);
  };
  let h: FileHelper;
  try {
    h = await start({ readOnly: [only], readWrite: [from, to], denied: [join(root, ...LAYOUT.blocked.split("\\"))] });
  } catch (e) {
    problem(e);
    return [...Object.values(I).map((what) => doneOf(what, null)), toldOf(MOVE_OUTSIDE, null)];
  }
  const move = async (path: string, dir: string, name: string, meanwhile?: () => void): Promise<string> => {
    const f = await h.open(path, false);
    try {
      const into = await h.open(dir, false);
      try {
        meanwhile?.();
        const m = await h.move(f.h, into.h, name);
        return m.moved ? "moved" : m.why;
      } finally {
        h.close(into.h);
      }
    } finally {
      h.close(f.h);
    }
  };
  try {
    await attempt(I.move, async () => {
      const name = MADE.move;
      return (await move(file(name), to, name)) === "moved" && has(join(to, name), name) && !existsSync(join(from, name));
    });
    await attempt(I.rename, async () => {
      const name = MADE.rename;
      return (await move(file(name), from, MADE.renamed)) === "moved" && has(join(from, MADE.renamed), name) && !existsSync(join(from, name));
    });
    await attempt(I.stands, async () => {
      const name = MADE.stands;
      const path = file(name);
      const code = await refusal(() => move(path, to, LAYOUT.file));
      return code !== null && EXISTS.has(code) && has(path, name) && has(join(to, LAYOUT.file), MADE_UP);
    });
    await attempt(I.busy, async () => {
      const name = MADE.moveBusy;
      const path = file(name);
      const code = await whileOpen(path, () => refusal(() => move(path, to, name)));
      return isBusy(code) && has(path, name) && !existsSync(join(to, name));
    });
    await attempt(I.changed, async () => {
      const name = MADE.swapped;
      const path = file(name);
      const other = MADE.other;
      const went = await move(path, to, name, () => {
        renameSync(path, path + MADE.aside);
        writeFileSync(path, other);
      });
      return went === "changed" && has(path, other) && has(path + MADE.aside, name) && !existsSync(join(to, name));
    });
    await outside(MOVE_OUTSIDE, () => move(file(MADE.leaving), only, MADE.leaving));
  } finally {
    h.stop();
  }
  return out;
}

/**
 * Puts made-up files in this PC's recycle bin and takes them out again; nothing else in it is looked at. `left`: one may still
 * be there.
 */
async function tryBin(
  root: string, start: NonNullable<HoldHelper["files"]>, bin: NonNullable<HoldHelper["recycleBin"]>, problem: (e: unknown) => void,
): Promise<{ items: Told[]; left: boolean }> {
  const folder = join(root, LAYOUT.save);
  const { out, attempt } = trier(problem);
  const I = BIN_ITEMS;
  const names = { put: MADE.bin, busy: MADE.binBusy, changed: MADE.binChanged };
  const at = (name: string): string => join(folder, name);
  const stands = (name: string): boolean => existsSync(at(name)) && readFileSync(at(name), "utf8") === name;
  const ids = new Map<string, string>();
  try {
    const h = await start({ readOnly: [], readWrite: [folder], denied: [] });
    try {
      for (const name of Object.values(names)) {
        writeFileSync(at(name), name);
        const f = await h.open(at(name), false);
        h.close(f.h);
        if (f.ids?.[0] === undefined) throw new Error("the disk gave the made file no identity");
        ids.set(name, f.ids[0]);
      }
    } finally {
      h.stop();
    }
  } catch (e) {
    problem(e);
    return { items: Object.values(I).map((what) => doneOf(what, null)), left: false };
  }

  /** What is in the recycle bin now, by the made file's name. */
  const inBin = new Map<string, string>();
  let lost = false;
  const put = async (name: string, id = ids.get(name)!): Promise<string> => {
    try {
      const r = await bin.bin(at(name), id);
      if (r.did === "binned") inBin.set(name, r.at);
      else if (r.did === "failed") problem(say("hold.trashFailed", { code: r.code ?? say("hold.noReason") }));
      return r.did;
    } finally {
      // Not told where it went: it cannot be taken out by the check.
      if (!inBin.has(name) && !existsSync(at(name))) lost = true;
    }
  };
  const back = async (name: string): Promise<string> => {
    const r = await bin.unbin(inBin.get(name)!, ids.get(name)!, at(name));
    if (r.did === "failed") problem(say("hold.untrashFailed", { code: r.code ?? say("hold.noReason") }));
    return r.did;
  };
  /** The file itself, and the note the system keeps beside it. */
  const isLeft = (place: string): boolean => existsSync(place) || existsSync(place.replace(/\$R(?=[^\\/]*$)/, () => "$I"));

  let wentIn = "";
  const places: string[] = [];
  await attempt(I.put, async () => {
    const did = await put(names.put);
    if (did === "no-bin") problem(say("hold.noTrash"));
    wentIn = inBin.get(names.put) ?? "";
    return did === "binned" && !existsSync(at(names.put));
  });
  if (wentIn === "") out.push(doneOf(I.stands, null), doneOf(I.back, null));
  else {
    places.push(wentIn);
    await attempt(I.stands, async () => {
      const other = MADE.arrived;
      writeFileSync(at(names.put), other);
      const did = await back(names.put);
      return did === "stands" && readFileSync(at(names.put), "utf8") === other;
    });
    rmSync(at(names.put), { force: true });
    await attempt(I.back, async () => (await back(names.put)) === "back" && stands(names.put));
  }
  await attempt(I.busy, async () => (await whileOpen(at(names.busy), () => put(names.busy))) === "held" && stands(names.busy));
  await attempt(I.changed, async () => (await put(names.changed, ids.get(names.busy)!)) === "changed" && stands(names.changed));

  // What an item above left there, one that went wrong included.
  for (const [name, place] of inBin) {
    if (!places.includes(place)) places.push(place);
    for (let i = 0; i < 3 && isLeft(place); i++) {
      if (i > 0) await sleep(500);
      rmSync(at(name), { force: true });
      await back(name).catch(problem);
    }
  }
  const left = lost || places.some(isLeft);
  if (left) problem(say("hold.trashLeft"));
  out.push(doneOf(I.left, places.length === 0 && !lost ? null : !left));
  return { items: out, left };
}

const sha256 = (b: Uint8Array | string): string => createHash("sha256").update(b).digest("hex");

async function tryOneDrive(
  dir: string,
  report: HoldReport,
  made: Made[],
  helper: HoldHelper,
  tryRound: (r: Round) => Promise<Told[]>,
  o: HoldCheckOptions,
): Promise<void> {
  const m = make(dir, made);
  report.oneDrive.tried = true;
  const online = [join(m.root, ...LAYOUT.open.split("\\"), ONLINE), join(m.root, ...LAYOUT.blocked.split("\\"), ONLINE)];
  for (const f of online) writeFileSync(f, MADE_UP);
  report.oneDrive.items.push(...(await tryRound(readingRound(m.root, { junctions: m.junctions.length === 2, hardLink: m.hardLink }))));

  // Asks OneDrive to keep these two online only, as [공간 확보] does; it does so once they are uploaded.
  const wait = o.onlineWaitMs ?? 90_000;
  const attempts = online.map((path, i) => ({ id: String(i), do: "attributes" as const, path }));
  const until = Date.now() + wait;
  let ready = false;
  while (!ready && Date.now() < until && !o.stopped()) {
    for (const f of online) await onlineOnly(f);
    await sleep(Math.min(3_000, wait));
    const now = await helper.free(attempts);
    ready = now.length === online.length && now.every((x) => x.ok && isOnlineOnly(x.text));
  }
  if (!ready) {
    report.oneDrive.note = say("hold.onlineLate");
    return;
  }
  // Not tried free first: a free read would bring the content to the PC, and nothing would be left to check.
  const r = onlineRound(m.root);
  const held = await helper.run(r.hold);
  report.oneDrive.items.push(...told(r, held.outcomes ?? [], new Set(r.items.map((i) => i.id))));
  if (!held.ok) report.oneDrive.note = say("hold.onlineSilent");
}

/** `attrib +U -P` on a file of the check's own. */
function onlineOnly(file: string): Promise<void> {
  const exe = join(process.env["SystemRoot"] ?? "C:\\Windows", "System32", "attrib.exe");
  return new Promise((r) => execFile(exe, ["+U", "-P", file], { windowsHide: true, timeout: 10_000 }, () => r()));
}

/** The helper's programs in `dir`. `onStart` is given how to stop the one running. */
export function holdHelper(dir: string, onStart: (stop: () => void) => void = () => {}): HoldHelper {
  const call = (exe: string, args: string[], input = ""): Promise<string> =>
    new Promise((resolve, reject) => {
      const child = spawn(join(dir, exe), args, { windowsHide: true, stdio: ["pipe", "pipe", "pipe"] });
      let out = "";
      let err = "";
      const timer = setTimeout(() => child.kill(), 90_000);
      onStart(() => child.kill());
      child.stdout.setEncoding("utf8").on("data", (s: string) => (out += s));
      child.stderr.setEncoding("utf8").on("data", (s: string) => (err += s));
      child.stdin.on("error", () => {});
      child.on("error", (e) => {
        clearTimeout(timer);
        reject(e);
      });
      child.on("close", (code) => {
        clearTimeout(timer);
        if (code === 0) resolve(out);
        else reject(new Error(`${exe} ${code === null ? "was stopped" : `ended with ${code}`}: ${err.slice(0, 300)}`));
      });
      child.stdin.end(input);
    });
  return {
    ...(fileHelperIn(dir)
      ? {
          files: async (hold: Parameters<NonNullable<HoldHelper["files"]>>[0]): Promise<FileHelper> => {
            const h = await helperPrograms(dir).start(hold);
            onStart(() => h.stop());
            return h;
          },
          recycleBin: helperPrograms(dir),
        }
      : {}),
    probe: async () => JSON.parse(await call("quring-hold.exe", ["probe"])),
    run: async ({ attempts, ...grants }) => JSON.parse(await call("quring-hold.exe", ["run"], JSON.stringify({ ...grants, attempts: attemptsHex(attempts) }))),
    free: async (attempts) => JSON.parse(await call("quring-hold-try.exe", [attemptsHex(attempts)])),
  };
}

/** The app carries the helper (a Windows build). */
export function holdHelperIn(dir: string): boolean {
  try {
    return ["quring-hold.exe", "quring-hold-try.exe"].every((f) => readdirSync(dir).includes(f));
  } catch {
    return false;
  }
}
