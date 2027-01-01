// The file helper's process (quvi-desktop/hold, `quring-files.exe`) and what it answers: one line of JSON each way.
import { type ChildProcessWithoutNullStreams, execFile, spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { join } from "node:path";
import { createInterface } from "node:readline";
import type { Listed } from "../../core/pcFind";
import type { LookedText } from "../../core/pcLook";
import type { Hold, OpenedFile, Place } from "../../core/pcPlaces";
import type { KeepPrograms } from "../pcUse/commandKeep";

/** The system's number for why it did not open or read; null when the helper itself is gone. */
export class HelperError extends Error {
  constructor(readonly code: number | null) {
    super(code === null ? "the file helper ended" : `the file helper: ${code}`);
  }
}

export interface HelperFile extends OpenedFile {
  h: number;
  folder: boolean;
  size: number;
  modified: number;
  onlineOnly: boolean;
}

export interface FileHelper {
  /** `content`: to read what is in it. Otherwise nothing of an online-only file is fetched. */
  open(path: string, content: boolean): Promise<HelperFile>;
  list(h: number): Promise<Listed[]>;
  read(h: number, offset: number, len: number): Promise<Buffer>;
  /** The words of an opened file, with the fingerprint of the bytes they came from (main/pcFiles/lookText.ts). */
  look?(h: number): Promise<LookedText & { sha256: string }>;
  /** A new file in the opened folder, or in the opened file's: gone when it is closed or the helper ends before it was placed. */
  make(h: number, name: string): Promise<HelperFile>;
  write(h: number, offset: number, data: Buffer): Promise<void>;
  /**
   * Puts the made file at `name` in its folder in one step, over the opened file `over` or where nothing stands, and closes it.
   * `content` and `was` are fingerprints: of what was written, and of what the change was made on.
   */
  place(h: number, name: string, content: string, over: { h: number; was: string } | null): Promise<Placed>;
  /** Gives the opened file a name in the opened folder `into`, where nothing stands, in one step, and closes it. */
  move(h: number, into: number, name: string): Promise<MovedTo>;
  close(h: number): void;
  /** Ends it at once, a read under way included. */
  stop(): void;
  readonly ended: boolean;
}

/** `why`: nothing failed and the old file stands (hold/src/bin/files.rs `Kept`). */
export type Placed = { placed: true; finalPath: string; size: number; modified: number } | { placed: false; why: "changed" | "readonly" | "names" | "attached" };

/** `why`: nothing failed and the file stands where it was (hold/src/bin/files.rs `Stays`). */
export type MovedTo = { moved: true; finalPath: string } | { moved: false; why: "changed" | "drive" };

/** What `quring-hold pc` tells; null where the system names no such folder. */
export interface PcFacts {
  home: string | null;
  homes: string | null;
  appData: (string | null)[];
  system: (string | null)[];
  desktop: string | null;
  documents: string | null;
  downloads: string | null;
  names: (string | null)[];
  drives: { root: string; kind: "fixed" | "removable" | "network" | "other" }[];
}

/**
 * `no-bin`: the system has no recycle bin for it, and the file stands. `lost`: the system deleted it for good and it could not be
 * written back; `at` is where what could be written stands, maybe a part only.
 */
export type BinPut = { did: "binned"; at: string } | { did: "lost"; at: string | null } | { did: "no-bin" | "changed" | "held" } | { did: "failed"; code: number | null };
export type BinBack = { did: "back" | "stands" | "gone" | "held" } | { did: "failed"; code: number | null };

/** What closes the blocked places to commands (main/pcUse/commandKeep.ts). */
export function keepPrograms(dir: string): KeepPrograms {
  const { ask } = asker(dir);
  const answer = async (verb: string, input: object): Promise<Record<string, unknown>> => {
    const a = await ask(verb, input, KEEP_MS);
    if (a["ok"] !== true) throw new Error(String(a["error"] ?? `quring-hold ${verb}`));
    return a;
  };
  const place = (p: Place): object => ({ path: p.path, id: p.id ?? null });
  return {
    through: join(dir, "quring-hold.exe"),
    close: async (places) => (await answer("close", { places: places.map(place) }))["places"] as Awaited<ReturnType<KeepPrograms["close"]>>,
    open: async (p, was, keep) => void (await answer("open", { place: place(p), was, keep })),
    reach: async (path) => (await answer("reach", { path }))["file"] as string | null,
  };
}

export interface HelperPrograms {
  /** Puts the file of this identity in the recycle bin, never deleting it for good (hold/src/bin.rs). Not held: only for a judged file. */
  bin(path: string, id: string): Promise<BinPut>;
  /** Takes back the one `bin` put at `at`, to where nothing stands. */
  unbin(at: string, id: string, to: string): Promise<BinBack>;
  /** Whether this PC's system can hold a program out of named places. Throws when it could not be asked. */
  canHold(): Promise<boolean>;
  facts(): Promise<PcFacts>;
  /** `hold` null: nothing but the app's own judgement holds it. */
  start(hold: Hold | null): Promise<FileHelper>;
}

const START_MS = 20_000;
/** A disk that wakes, or a large file on its way. */
const BIN_MS = 120_000;
/** A folder with very many files, closed for the first time. */
const KEEP_MS = 30 * 60_000;

/** The app carries the helper (a Windows build). */
export const fileHelperIn = (dir: string): boolean => ["quring-hold.exe", "quring-files.exe"].every((f) => existsSync(join(dir, f)));

function asker(dir: string): { hold: string; ask(verb: string, input?: object, ms?: number): Promise<Record<string, unknown>> } {
  const hold = join(dir, "quring-hold.exe");
  const ask = (verb: string, input?: object, ms = input ? BIN_MS : START_MS): Promise<Record<string, unknown>> =>
    new Promise((resolve, reject) => {
      const child = execFile(hold, [verb], { windowsHide: true, timeout: ms }, (e, out) => {
        if (e) return reject(new Error(`quring-hold ${verb} did not answer`));
        try {
          resolve(JSON.parse(out) as Record<string, unknown>);
        } catch (bad) {
          reject(bad as Error);
        }
      });
      child.stdin?.on("error", () => {});
      child.stdin?.end(input ? JSON.stringify(input) : "");
    });
  return { hold, ask };
}

export function helperPrograms(dir: string): HelperPrograms {
  const { hold, ask } = asker(dir);
  return {
    canHold: async () => {
      const p = await ask("probe");
      if (p["ok"] !== true) throw new Error("this PC did not say whether it can hold a program");
      return p["holds"] === true;
    },
    bin: async (path, id) => (await ask("bin", { path, id })) as unknown as BinPut,
    unbin: async (at, id, to) => (await ask("unbin", { at, id, to })) as unknown as BinBack,
    facts: async () => (await ask("pc")) as unknown as PcFacts,
    start: (h) => {
      const child = h ? spawn(hold, ["serve"], { windowsHide: true }) : spawn(join(dir, "quring-files.exe"), [], { windowsHide: true });
      if (h) child.stdin.write(JSON.stringify({ readOnly: h.readOnly, readWrite: h.readWrite ?? [], denied: h.denied }) + "\n");
      return connect(child);
    },
  };
}

type Answer = { n?: number | null; ok?: boolean; code?: number | null; ready?: boolean } & Record<string, unknown>;

/** The helper behind a started process, once it says it is ready. */
export function connect(child: ChildProcessWithoutNullStreams, startMs = START_MS): Promise<FileHelper> {
  const waiting = new Map<number, { done(a: Answer): void; failed(e: Error): void }>();
  let last = 0;
  let ended = false;
  const stop = (): void => {
    ended = true;
    child.stdin.end();
    child.kill();
  };
  const ask = (action: Record<string, unknown>): Promise<Answer> =>
    new Promise((done, failed) => {
      if (ended) return failed(new HelperError(null));
      const n = ++last;
      waiting.set(n, { done, failed });
      child.stdin.write(JSON.stringify({ n, ...action }) + "\n");
    });
  const helper: FileHelper = {
    open: async (path, content) => (await ask({ do: "open", path, content })) as unknown as HelperFile,
    list: async (h) => (await ask({ do: "list", h }))["entries"] as Listed[],
    read: async (h, offset, len) => Buffer.from((await ask({ do: "read", h, offset, len }))["data"] as string, "base64"),
    look: async (h) => (await ask({ do: "look", h })) as unknown as LookedText & { sha256: string },
    make: async (h, name) => (await ask({ do: "make", h, name })) as unknown as HelperFile,
    write: async (h, offset, data) => void (await ask({ do: "write", h, offset, data: data.toString("base64") })),
    place: async (h, name, content, over) => (await ask({ do: "place", h, name, content, over })) as unknown as Placed,
    move: async (h, into, name) => (await ask({ do: "move", h, into, name })) as unknown as MovedTo,
    close: (h) => void ask({ do: "close", h }).catch(() => undefined),
    stop,
    get ended() {
      return ended;
    },
  };
  return new Promise((ready, failed) => {
    const timer = setTimeout(() => over(), startMs);
    const over = (): void => {
      clearTimeout(timer);
      if (!ended) stop();
      failed(new Error("the file helper did not start"));
      for (const w of waiting.values()) w.failed(new HelperError(null));
      waiting.clear();
    };
    child.on("error", over);
    child.on("close", over);
    child.stdin.on("error", () => {});
    child.stderr.resume();
    createInterface({ input: child.stdout }).on("line", (line) => {
      let a: Answer;
      try {
        a = JSON.parse(line) as Answer;
      } catch {
        // Not a line of the helper's: what it answers next cannot be told apart any more.
        return over();
      }
      if (a.ready === true) {
        clearTimeout(timer);
        return ready(helper);
      }
      const w = typeof a.n === "number" ? waiting.get(a.n) : undefined;
      if (!w) return over();
      waiting.delete(a.n!);
      if (a.ok === true) w.done(a);
      else w.failed(new HelperError(typeof a.code === "number" ? a.code : 0));
    });
  });
}
