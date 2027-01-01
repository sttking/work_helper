// Finds and reads files of this PC through the helper. Each file and folder is opened first and judged by what was opened
// (PCF-I4), and what is read comes through that same opening. The helper is started held where the system can hold it (PCF-I7).
import { createHash, randomUUID } from "node:crypto";
import { win32 } from "node:path";
import { looksSecret } from "../../core/pcAsks";
import { type Grant, grantFor, inGranted, tooWide, withAbove } from "../../core/pcGrants";
import { type Hit, hitsIn } from "../../core/pcOffer";
import { find, type FindQuery, type Folders, type Found, type Start } from "../../core/pcFind";
import { closedWhy, type Closed, holdFor, holdForGrants, type Lists, parts, type Place, plain, refusedForm, startsWith, TOLD } from "../../core/pcPlaces";
import { Refused } from "../relay/callKinds";
import { type FileHelper, type HelperFile, HelperError, type HelperPrograms } from "./fileHelper";
import { type Looked, LookTexts } from "./lookText";
import { deploymentLists, type Disk, type PcNow, pcNow, realPlaces } from "./thisPc";
import { say } from "../../core/i18n";

export type HeldBy = "system" | "app";

/** What the deployment sets, as it comes with each call (PCF-C5). */
export interface Policy {
  blocked: readonly string[];
  heldOnly: boolean;
  maxBytes: number | null;
}

export interface PcFilesDeps {
  programs: HelperPrograms;
  disk: Disk;
  /** The person's own list, now. */
  personal(): readonly Place[];
  /** The identities of the folders the deployment's list names, kept on this PC: the list itself has paths only. */
  deployment: {
    /** Those seen at these paths so far. */
    seen(paths: readonly string[]): readonly Place[];
    /** Throws when they cannot be kept. */
    saw(places: readonly Place[]): void;
  };
  /** Folders of the app's own, closed always. */
  own: readonly string[];
  /** Whether the grant still stands: asked before each part that is read. */
  holds(grant: string): boolean;
  env: Readonly<Record<string, string | undefined>>;
  /** For this PC's own record: what was refused as closed. */
  refused?(path: string, why: Closed): void;
  now?(): number;
}

export const FIND_MS = 30_000;
/** How long this PC looks for places to offer: the person waits for the window. */
export const OFFER_MS = 5_000;
const IDLE_MS = 120_000;
export const PART = 4 * 1024 * 1024;

export const NOT_HELD = (): string => say("pc.noHold");
export const HELD_ONLY = (): string => say("pc.holdUnsupported");
export const NETWORK = (): string => say("pc.networkDrive");
/** Said of any path outside the granted places, whether or not something is there (PCF-I17). */
export const NOT_GRANTED = (): string => say("pc.notOpen");
const LOCKED = (): string => say("pc.busy");
const UNREAD = (): string => say("pc.unread");
/** The person opened the place for reading: they are asked for changes first (PCF-I19). */
export const FOR_READING = (): string => say("pc.readOnly");
export const PROTECTED = (): string => say("pc.encrypted");
export const CHANGED = (): string => say("pc.changedReading");
export const STOPPED_HELPER = (): string => say("pc.helperStopped");

/** One started helper, with the lists it was started for. */
interface Session {
  places: string;
  helper: FileHelper;
  held: HeldBy;
  now: PcNow;
  lists: Lists;
  /** The folders directly under this PC's drives that are open. */
  roots: string[];
  /** The grants it was started for, each with the identities its place was seen with. Null: only for names, to offer places by. */
  granted: Granted[] | null;
  /** The words of a file, by a helper of its own held as this one. */
  texts: LookTexts;
}

interface Granted {
  grant: Grant;
  ids: readonly string[] | null;
}

/** A session from its start to its last use. A new grant starts another beside it, and what is under way goes on. */
interface Slot {
  grants: readonly Grant[] | null;
  session: Promise<Session>;
  live: Session | null;
  users: number;
  idle?: NodeJS.Timeout;
}

/** What stands at a path the person picked or this PC offers, before it is granted. */
export type Seen = { why: null; path: string; folder: boolean; ids: readonly string[] | null } | { why: "gone" | "closed" | "wide" | "network" };

/** An opened, judged and looked-through file, not read out yet. */
export interface Ready {
  name: string;
  /** Its real place. */
  path: string;
  size: number;
  modified: number;
  sha256: string;
  held: HeldBy;
  /** The grant it is read by. */
  grant: Grant;
  /** A form of a key stands in its bytes as they are. */
  looksSecret: boolean;
  /** Its words, for the look (PCF-I6); from `until` on it is told as one that cannot be read. */
  words(until: number): Promise<Looked>;
  /** The next part from `offset` on, never past the size. Throws when the helper or the lists are not the same any more. */
  part(offset: number): Promise<Buffer>;
  close(): void;
}

/** What is put on this PC, whole on this PC already or not. */
export interface NewContent {
  size: number;
  sha256: string;
  /** From `offset` on, never empty before the end. */
  part(offset: number): Promise<Buffer>;
}

/** What came of a save. Unless it is `saved` the file stands as it was. */
export type Saved =
  | { did: "saved"; path: string; size: number; sha256: string; was: string; grant: Grant; kept: string }
  /** Another program has it open to write. */
  | { did: "held" }
  /** It is not what the change was made on; `now` is the fingerprint of what stands. */
  | { did: "changed"; now: string | null }
  /** A new file cannot take its place without losing what the person gave it. */
  | { did: "cannot"; why: "readonly" | "names" | "attached" };

export type Made = { did: "made"; path: string; size: number; sha256: string; grant: Grant } | { did: "stands" };

/** What came of a move. Unless it is `moved` the file stands where it was. */
export type Moved =
  | { did: "moved"; from: string; path: string; grant: Grant }
  /** Another program has it open. */
  | { did: "held" }
  /** Another file stands there: a move is never onto one. */
  | { did: "stands" }
  /** It was exchanged for another while it was moved. */
  | { did: "changed" }
  /** The two places are on two drives. */
  | { did: "drive" };

/** What came of a delete. Unless it is `binned` the file stands. */
export type Deleted =
  | { did: "binned"; path: string; grant: Grant; at: string; file: string }
  | { did: "held" }
  | { did: "changed" }
  /** The system has no recycle bin for it: it is not deleted for good. */
  | { did: "no-bin" };

/** `gone`: it is no longer in the recycle bin. */
export type TakenBack = { did: "back"; path: string; grant: Grant } | { did: "stands" | "gone" | "held" };

/** Keeps what stood in the file at `place` and gives the version's id; throws when it cannot, and nothing is changed (PCF-I10). */
export type Keep = (place: string, content: Buffer) => Promise<string>;

/** Refused because another program has the file open. */
class Locked extends Refused {}

/** Refused because the place is granted for reading only. */
export class ForReading extends Refused {
  constructor(readonly grant: Grant | null) {
    super(FOR_READING());
  }
}

const NOT_WRITTEN = (): string => say("pc.unwritten");
const NOT_DELETED = (): string => say("pc.untrashed");
const lost = (at: string | null): string =>
  say("pc.trashLost") +
  (at === null ? say("pc.trashNothing") : say("pc.trashPart", { at }));
/** The program was stopped or gave no answer on the way. */
const BIN_UNKNOWN = (): string => say("pc.trashSilent");
const NOT_MOVED = (): string => say("pc.unmoved");
const FULL = (): string => say("pc.diskFull");

/** What went wrong while a file was written, in words for the conversation. */
function writing(e: unknown): unknown {
  if (!(e instanceof HelperError)) return e;
  return new Refused(e.code === null ? STOPPED_HELPER() : e.code === 112 || e.code === 39 || e.code === 28 ? FULL() : NOT_WRITTEN(), { cause: e });
}

/** A name the system would change, or that leads to a device or a stream. */
const refusedName = (n: string): boolean => /[. ]$|[<>:"/\\|?*\u0000-\u001f]/.test(n) || /^(con|prn|aux|nul|com[0-9¹²³]|lpt[0-9¹²³]|conin\$|conout\$)(\.|$)/i.test(n) || n === "";

export const EXISTS = new Set([80, 183, 17]);

/** Heads of the files that document-protection programs write. */
const PROTECTED_HEADS = ["\x9b\x20DRMONE", "SCDSA00", "<## NASCA DRM FILE"].map((h) => Buffer.from(h, "latin1"));

export class PcFiles {
  private readonly slots = new Map<string, Slot>();
  private canHold: boolean | null = null;

  constructor(private readonly d: PcFilesDeps) {}

  /** Ends every helper: [지금 모두 중지], a changed list, the app's end. */
  stop(): void {
    for (const key of [...this.slots.keys()]) this.end(key);
  }

  /** Ends what runs by one grant (PCF-I19). */
  stopGrant(id: string): void {
    for (const [key, slot] of [...this.slots]) if (slot.grants?.some((g) => g.id === id)) this.end(key);
  }

  private end(key: string): void {
    const slot = this.slots.get(key);
    if (!slot) return;
    this.slots.delete(key);
    clearTimeout(slot.idle);
    slot.live = null;
    void slot.session
      .then((x) => {
        x.helper.stop();
        x.texts.stop();
      })
      .catch(() => undefined);
  }

  /** Which of the two holds on this PC, for the person to be told. */
  async heldBy(): Promise<HeldBy> {
    this.canHold ??= await this.d.programs.canHold();
    return this.canHold ? "system" : "app";
  }

  /** Finds in the granted places only (PCF-C4). */
  async find(q: FindQuery & { in: string | null }, grants: readonly Grant[], policy: Policy, stopped: () => boolean): Promise<Found & { held: HeldBy }> {
    if (q.in !== null && !inGranted(q.in, grants)) throw new Refused(NOT_GRANTED());
    if (grants.length === 0) return { files: [], more: false, notLookedAt: [], held: await this.heldBy() };
    return this.using(policy, grants, async (s, key) => {
      const now = this.d.now ?? Date.now;
      const until = now() + FIND_MS;
      const at = this.folders(s);
      const starts = await this.starts(s, q.in, at);
      let late = false;
      const looking = find(q, starts, at, () => late || stopped() || now() >= until);
      // One folder can hang longer than the whole find may take: a disk that wakes, a program that filters its files.
      const files: Found["files"] = [];
      let timer: NodeJS.Timeout | undefined;
      const hung = new Promise<Found>((end) => {
        timer = setTimeout(() => {
          late = true;
          this.end(key);
          end({ files: files.slice(0, q.limit), more: false, notLookedAt: starts.map((x) => x.label) });
        }, FIND_MS + 2_000);
      });
      const kept: Folders = at;
      const file = kept.file.bind(kept);
      kept.file = async (p) => {
        const f = await file(p);
        if (f && !late) files.push(f);
        return f;
      };
      try {
        const found = await Promise.race([looking, hung]);
        return { ...found, held: s.held };
      } finally {
        clearTimeout(timer);
        looking.catch(() => undefined);
      }
    });
  }

  /** Opens a file and looks through all of it, sending nothing. Throws {@link Refused}, in words for the conversation. */
  async ready(path: string, grants: readonly Grant[], policy: Policy): Promise<Ready> {
    // Before anything is opened: that a file is or is not there is not told of a place nobody granted.
    if (!inGranted(path, grants)) throw new Refused(NOT_GRANTED());
    return this.using(policy, grants, async (s, key) => {
      // Without its content first: that another program holds a file, or that it is protected, is said of an open place only.
      const seen = await this.open(s, path, false);
      s.helper.close(seen.h);
      if (seen.folder) throw new Refused(say("pc.folderRead"));
      if (policy.maxBytes !== null && seen.size > policy.maxBytes) throw new Refused(say("pc.tooBig"));
      const f = await this.open(s, path, true);
      try {
        const { sha256, secret } = await this.lookThrough(s, f);
        const name = win32.basename(plain(f.finalPath));
        const grant = this.grantOf(f, s)!;
        // Counted as in use until it is closed: it may wait for the person's answer longer than an unused helper is kept.
        const slot = this.slots.get(key);
        if (!slot) throw new Refused(STOPPED_HELPER());
        slot.users++;
        let open = true;
        return {
          name,
          path: plain(f.finalPath),
          size: f.size,
          modified: f.modified,
          sha256,
          held: s.held,
          grant,
          looksSecret: secret,
          words: (until) => s.texts.of(plain(f.finalPath), sha256, until),
          part: async (offset) => {
            if (slot.live !== s || s.helper.ended || s.places !== this.placesOf(policy) || !this.d.holds(grant.id)) throw new Refused(STOPPED_HELPER());
            return this.reading(() => s.helper.read(f.h, offset, Math.min(PART, f.size - offset)));
          },
          close: () => {
            if (!open) return;
            open = false;
            s.helper.close(f.h);
            this.left(key, slot);
          },
        };
      } catch (e) {
        s.helper.close(f.h);
        throw e;
      }
    });
  }

  /**
   * Puts `content` in the place of what stands in a file the person granted for changes. `readAs` is the fingerprint of what the
   * change was made on: when anything else stands, nothing is written (PCF-I11).
   */
  async save(path: string, readAs: string, content: NewContent, grants: readonly Grant[], policy: Policy, keep: Keep): Promise<Saved> {
    const at = await this.forChanges(path, grants, policy);
    if (at.folder) throw new Refused(say("pc.folderSave"));
    return this.using(
      policy,
      grants,
      async (s) => {
        let f: HelperFile;
        try {
          f = await this.open(s, at.path, true);
        } catch (e) {
          if (e instanceof Locked) return { did: "held" };
          throw e;
        }
        try {
          const grant = this.changing(f, s);
          const stood = await this.all(s, f);
          const was = createHash("sha256").update(stood).digest("hex");
          if (was !== readAs) return { did: "changed", now: was };
          const made = await this.fill(s, f, content, () => this.still(s, policy, grant));
          try {
            const kept = await keep(plain(f.finalPath), stood);
            this.still(s, policy, grant);
            const name = win32.basename(plain(f.finalPath));
            const p = await s.helper.place(made.h, name, content.sha256, { h: f.h, was });
            if (p.placed) return { did: "saved", path: plain(p.finalPath), size: p.size, sha256: content.sha256, was, grant, kept };
            return p.why === "changed" ? { did: "changed", now: null } : { did: "cannot", why: p.why };
          } catch (e) {
            s.helper.close(made.h);
            if (e instanceof HelperError && (e.code === 32 || e.code === 33)) return { did: "held" };
            throw e;
          }
        } catch (e) {
          throw writing(e);
        } finally {
          s.helper.close(f.h);
        }
      },
      [win32.dirname(at.path)],
    );
  }

  /** Makes a file where none stands, in a folder the person granted for changes. */
  async create(path: string, content: NewContent, grants: readonly Grant[], policy: Policy): Promise<Made> {
    const asked = win32.normalize(path);
    const name = win32.basename(asked);
    // The system would drop such an ending, and the file would stand under another name than the one judged.
    if (refusedName(name)) throw new Refused(say("pc.badName"));
    const at = await this.forChanges(win32.dirname(asked), grants, policy);
    if (!at.folder) throw new Refused(TOLD());
    return this.using(
      policy,
      grants,
      async (s) => {
        const folder = await this.open(s, at.path, false);
        try {
          const made = await this.fill(s, folder, content, () => this.still(s, policy, null));
          try {
            const grant = this.willStand(made, folder, name, s);
            this.still(s, policy, grant);
            const p = await s.helper.place(made.h, name, content.sha256, null);
            if (!p.placed) throw new Refused(NOT_WRITTEN());
            return { did: "made", path: plain(p.finalPath), size: p.size, sha256: content.sha256, grant };
          } catch (e) {
            s.helper.close(made.h);
            if (e instanceof HelperError && e.code !== null && EXISTS.has(e.code)) return { did: "stands" };
            throw e;
          }
        } catch (e) {
          throw writing(e);
        } finally {
          s.helper.close(folder.h);
        }
      },
      [at.path],
    );
  }

  /** Puts one file elsewhere, or under another name, where both places are granted for changes. */
  async move(path: string, to: string, grants: readonly Grant[], policy: Policy): Promise<Moved> {
    const asked = win32.normalize(to);
    const name = win32.basename(asked);
    if (refusedName(name)) throw new Refused(say("pc.badPlaceName"));
    const at = await this.forChanges(path, grants, policy);
    if (at.folder) throw new Refused(say("pc.folderMove"));
    const into = await this.forChanges(win32.dirname(asked), grants, policy);
    if (!into.folder) throw new Refused(TOLD());
    return this.using(
      policy,
      grants,
      async (s) => {
        const f = await this.open(s, at.path, false);
        try {
          const folder = await this.open(s, into.path, false);
          try {
            const from = this.changing(f, s);
            const grant = this.willStand(f, folder, name, s);
            this.still(s, policy, from);
            this.still(s, policy, grant);
            const m = await s.helper.move(f.h, folder.h, name);
            return m.moved ? { did: "moved", from: plain(f.finalPath), path: plain(m.finalPath), grant } : { did: m.why };
          } finally {
            s.helper.close(folder.h);
          }
        } catch (e) {
          if (e instanceof HelperError && (e.code === 32 || e.code === 33)) return { did: "held" };
          if (e instanceof HelperError && e.code !== null && EXISTS.has(e.code)) return { did: "stands" };
          if (e instanceof HelperError) throw new Refused(e.code === null ? STOPPED_HELPER() : NOT_MOVED(), { cause: e });
          throw e;
        } finally {
          s.helper.close(f.h);
        }
      },
      [win32.dirname(at.path), into.path],
    );
  }

  /** Puts one file of a place granted for changes in the recycle bin. */
  async delete(path: string, grants: readonly Grant[], policy: Policy): Promise<Deleted> {
    if (!inGranted(path, grants)) throw new Refused(NOT_GRANTED());
    const judged = await this.using(policy, grants, async (s) => {
      const f = await this.open(s, path, false);
      s.helper.close(f.h);
      if (f.folder) throw new Refused(say("pc.folderDelete"));
      const grant = this.changing(f, s);
      this.still(s, policy, grant);
      return { path: plain(f.finalPath), file: f.ids?.[0], grant };
    });
    // Without an identity the system could be told only a name, which may lead to another file by then.
    if (judged.file === undefined) return { did: "no-bin" };
    const r = await this.d.programs.bin(judged.path, judged.file).catch((e: unknown) => {
      throw new Refused(BIN_UNKNOWN(), { cause: e });
    });
    if (r.did === "failed") throw new Refused(NOT_DELETED());
    if (r.did === "lost") throw new Refused(lost(r.at));
    return r.did === "binned" ? { did: "binned", path: judged.path, grant: judged.grant, at: r.at, file: judged.file } : { did: r.did };
  }

  /** Takes back what `delete` put in the recycle bin, to a place judged as for a new file. */
  async takeBack(was: { at: string; file: string }, to: string, grants: readonly Grant[], policy: Policy): Promise<TakenBack> {
    const name = win32.basename(to);
    if (refusedName(name)) throw new Refused(say("pc.badPlaceName"));
    const into = await this.forChanges(win32.dirname(to), grants, policy);
    if (!into.folder) throw new Refused(TOLD());
    return this.using(policy, grants, async (s) => {
      const folder = await this.open(s, into.path, false);
      try {
        const file: HelperFile = { h: 0, finalPath: "", names: null, ids: [was.file], folder: false, size: 0, modified: 0, onlineOnly: false };
        const grant = this.willStand(file, folder, name, s);
        this.still(s, policy, grant);
        const path = win32.join(into.path, name);
        const r = await this.d.programs.unbin(was.at, was.file, path).catch((e: unknown) => {
          throw new Refused(BIN_UNKNOWN(), { cause: e });
        });
        if (r.did === "failed") throw new Refused(say("pc.untrashRefused"));
        return r.did === "back" ? { did: "back", path, grant } : { did: r.did };
      } finally {
        s.helper.close(folder.h);
      }
    });
  }

  /** Judges a file by the place it is about to have in the opened folder, before it is there. */
  private willStand(f: HelperFile, folder: HelperFile, name: string, s: Session): Grant {
    const above = this.whole(folder, s)!.ids;
    const final = `${folder.finalPath}\\${name}`;
    const will: HelperFile = { ...f, aboveUnread: false, finalPath: final, names: [final], ids: above && f.ids && [f.ids[0]!, ...above] };
    const why = this.judged(will, s);
    if (why !== null) {
      this.d.refused?.(plain(final), why);
      throw new Refused(TOLD());
    }
    return this.changing(will, s);
  }

  /** The judged place of what is changed, seen by a helper that can change nothing. */
  async forChanges(path: string, grants: readonly Grant[], policy: Policy): Promise<{ path: string; folder: boolean; grant: Grant }> {
    if (!inGranted(path, grants)) throw new Refused(NOT_GRANTED());
    return this.using(policy, grants, async (s) => {
      const f = await this.open(s, path, false);
      s.helper.close(f.h);
      return { path: plain(f.finalPath), folder: f.folder, grant: this.changing(f, s) };
    });
  }

  private changing(f: HelperFile, s: Session): Grant {
    const whole = this.whole(f, s);
    const all = (s.granted ?? []).map((g) => g.grant);
    const grant = whole === null ? null : grantFor(whole, all.filter((g) => g.changes));
    if (grant === null) throw new ForReading(whole && grantFor(whole, all));
    return grant;
  }

  /** Throws when the lists, or the grant, are not as they were when this was judged. */
  private still(s: Session, policy: Policy, grant: Grant | null): void {
    if (s.helper.ended || s.places !== this.placesOf(policy) || (grant !== null && !this.d.holds(grant.id))) throw new Refused(STOPPED_HELPER());
  }

  private async all(s: Session, f: HelperFile): Promise<Buffer> {
    const parts: Buffer[] = [];
    for (let at = 0; at < f.size; ) {
      const part = await this.reading(() => s.helper.read(f.h, at, Math.min(PART, f.size - at)));
      if (part.length === 0) throw new Refused(CHANGED());
      if (at === 0 && PROTECTED_HEADS.some((h) => part.subarray(0, h.length).equals(h))) throw new Refused(PROTECTED());
      parts.push(part);
      at += part.length;
    }
    return Buffer.concat(parts);
  }

  /** The new content in a file of its own in the very folder that was judged. */
  private async fill(s: Session, beside: HelperFile, content: NewContent, still: () => void): Promise<HelperFile> {
    const made = await s.helper.make(beside.h, `~save-${randomUUID().slice(0, 8)}.tmp`);
    try {
      const folder = beside.folder ? beside.finalPath : win32.dirname(beside.finalPath);
      const own = beside.folder ? beside.ids?.[0] : beside.ids?.[1];
      // The folder may have been exchanged between the judgement and the making.
      if (win32.dirname(made.finalPath).toUpperCase() !== folder.toUpperCase() || made.ids?.[1] !== own) throw new Refused(STOPPED_HELPER());
      for (let at = 0; at < content.size; ) {
        still();
        const part = await content.part(at);
        if (part.length === 0 || at + part.length > content.size) throw new Refused(NOT_WRITTEN());
        await s.helper.write(made.h, at, part);
        at += part.length;
      }
      return made;
    } catch (e) {
      s.helper.close(made.h);
      throw e;
    }
  }

  /**
   * A place the person or an agent names to be closed, with its folder's own identity (PCF-I4), or null when it is not there
   * or is closed already: the two are not told apart, since an agent may ask (PCF-I17). Nothing in it is read.
   */
  async place(path: string, policy: Policy): Promise<Place | null> {
    const seen = await this.seen(path, policy);
    if (seen.why === null) return { path: seen.path, ...(seen.ids ? { id: seen.ids[0]! } : {}) };
    // Not opened (it can hang), so whether it is there is not told either.
    return seen.why === "network" || seen.why === "wide" ? { path: win32.normalize(path) } : null;
  }

  /** What stands at the path, for the app's window alone. Nothing in it is read. `again`: look once more for one just made. */
  async seen(path: string, policy: Policy, again = true): Promise<Seen> {
    const look = (): Promise<{ seen: Seen; held: HeldBy }> =>
      this.using(policy, null, async (s) => {
        const as = (seen: Seen): { seen: Seen; held: HeldBy } => ({ seen, held: s.held });
        if (refusedForm(path, s.now.pc)) return as({ why: "closed" });
        if (/^[\\/]{2}/.test(path) || this.onNetworkDrive(s, path)) return as({ why: "network" });
        if (tooWide(path, true, s.now.pc)) return as({ why: "wide" });
        let f: HelperFile;
        try {
          f = await s.helper.open(win32.normalize(path), false);
        } catch (e) {
          if (e instanceof HelperError && e.code !== null) return as({ why: "gone" });
          throw new Refused(STOPPED_HELPER());
        }
        s.helper.close(f.h);
        if (this.judged(f, s) !== null) return as({ why: "closed" });
        if (tooWide(f.finalPath, f.folder, s.now.pc)) return as({ why: "wide" });
        return as({ why: null, path: plain(f.finalPath), folder: f.folder, ids: f.ids });
      });
    const first = await look();
    if (!again || first.seen.why !== "gone" || first.held !== "system") return first.seen;
    // A folder made under a drive after the helper started is closed to it until it starts again.
    this.end(this.keyOf(policy, null));
    return (await look()).seen;
  }

  /** Files and folders by the words in their names, to offer places by (PCF-I20): in the open part of this PC, for a few seconds. */
  async hits(words: readonly string[], policy: Policy): Promise<{ hits: Hit[]; now: PcNow }> {
    return this.using(policy, null, async (s, key) => {
      const until = (this.d.now ?? Date.now)() + OFFER_MS;
      const n = s.now;
      const nearest = [n.desktop, n.documents, n.downloads].filter((p): p is string => p !== null);
      const hits: Hit[] = [];
      const at = this.folders(s);
      const looking = hitsIn(words, [{ label: "", folders: [...nearest, ...s.roots] }], at, () => (this.d.now ?? Date.now)() >= until, hits);
      let timer: NodeJS.Timeout | undefined;
      // A folder that hangs ends the looking, and what was found is used.
      const hung = new Promise<void>((end) => {
        timer = setTimeout(() => {
          this.end(key);
          end();
        }, OFFER_MS + 1_000);
      });
      await Promise.race([looking, hung]).finally(() => clearTimeout(timer));
      looking.catch(() => undefined);
      return { hits: [...hits], now: n };
    });
  }

  private async lookThrough(s: Session, f: HelperFile): Promise<{ sha256: string; secret: boolean }> {
    const hash = createHash("sha256");
    let secret = false;
    let tail = "";
    for (let at = 0; at < f.size; ) {
      const part = await this.reading(() => s.helper.read(f.h, at, Math.min(PART, f.size - at)));
      if (part.length === 0) throw new Refused(CHANGED());
      if (at === 0 && PROTECTED_HEADS.some((h) => part.subarray(0, h.length).equals(h))) throw new Refused(PROTECTED());
      hash.update(part);
      if (!secret) {
        // Text in two-byte letters holds a zero beside each; without them the forms read the same.
        const text = tail + part.toString("latin1").replaceAll("\0", "");
        secret = looksSecret("", text);
        // Longer than any of the forms, which may lie across two parts.
        tail = text.slice(-256);
      }
      at += part.length;
    }
    return { sha256: hash.digest("hex"), secret };
  }

  private async reading<T>(work: () => Promise<T>): Promise<T> {
    try {
      return await work();
    } catch (e) {
      if (e instanceof HelperError) {
        if (e.code === 32 || e.code === 33) throw new Locked(LOCKED());
        throw new Refused(e.code === null ? STOPPED_HELPER() : UNREAD());
      }
      throw e;
    }
  }

  /** Opened and let through; else closed again and refused with the one sentence. */
  private async open(s: Session, path: string, content: boolean): Promise<HelperFile> {
    if (refusedForm(path, s.now.pc)) {
      this.d.refused?.(path, "form");
      throw new Refused(TOLD());
    }
    let f: HelperFile;
    try {
      f = await s.helper.open(win32.normalize(path), content);
    } catch (e) {
      if (!(e instanceof HelperError)) throw e;
      if (e.code === null) throw new Refused(STOPPED_HELPER());
      if (content && (e.code === 32 || e.code === 33)) throw new Locked(LOCKED());
      throw new Refused(TOLD());
    }
    const why = this.judged(f, s);
    if (why === null) return f;
    s.helper.close(f.h);
    this.d.refused?.(plain(f.finalPath), why);
    throw new Refused(TOLD());
  }

  /** A judgement that fails closes. The blocked places come first: one inside a granted folder stays closed (PCF-I18). */
  private judged(f: HelperFile, s: Session): Closed | null {
    try {
      const whole = this.whole(f, s);
      if (whole === null) return "unsure";
      return closedWhy(whole, s.now.pc, s.lists) ?? (s.granted !== null && this.grantOf(whole, s) === null ? "not-granted" : null);
    } catch {
      return "unsure";
    }
  }

  /** The file with the identities of all the folders above it; null when they cannot be told. */
  private whole(f: HelperFile, s: Session): HelperFile | null {
    if (f.aboveUnread !== true) return f;
    const ids = s.granted === null ? null : withAbove(f, s.granted);
    return ids === null ? null : { ...f, ids, aboveUnread: false };
  }

  private grantOf(f: HelperFile, s: Session): Grant | null {
    const whole = this.whole(f, s);
    return whole === null || s.granted === null ? null : grantFor(whole, s.granted.map((g) => g.grant));
  }

  private folders(s: Session): Folders {
    const opened = async <T>(path: string, use: (f: HelperFile) => Promise<T | null>): Promise<T | null> => {
      let f: HelperFile;
      try {
        f = await s.helper.open(path, false);
      } catch (e) {
        if (e instanceof HelperError && e.code !== null) return null;
        throw new Refused(STOPPED_HELPER());
      }
      try {
        return this.judged(f, s) === null ? await use(f) : null;
      } catch (e) {
        if (e instanceof HelperError && e.code !== null) return null;
        throw e;
      } finally {
        s.helper.close(f.h);
      }
    };
    return {
      list: (path) =>
        opened(path, async (f) =>
          f.folder ? { key: f.ids?.[0] ?? f.finalPath.toUpperCase(), path: plain(f.finalPath), entries: await s.helper.list(f.h) } : null,
        ),
      file: (path) =>
        opened(path, async (f) => {
          const grant = this.grantOf(f, s)?.id;
          return f.folder ? null : { path: plain(f.finalPath), size: f.size, modified: f.modified, onlineOnly: f.onlineOnly, ...(grant ? { grant } : {}) };
        }),
    };
  }

  private onNetworkDrive(s: Session, path: string): boolean {
    return s.now.networkDrives.includes(path.slice(0, 2).toUpperCase());
  }

  private async starts(s: Session, where: string | null, at: Folders): Promise<Start[]> {
    if (where !== null) {
      const path = win32.normalize(where);
      if (refusedForm(where, s.now.pc) || (await at.list(path)) === null) throw new Refused(TOLD());
      return [{ label: say("pc.saidFolder"), folders: [path] }];
    }
    return (s.granted ?? []).map(({ grant: { kind, place } }) => {
      const label = win32.basename(place.path);
      return kind === "file" ? { label, folders: [], files: [place.path] } : { label, folders: [place.path] };
    });
  }

  /**
   * `work` with a helper started for the lists and grants as they are now; it ends some time after its last use. `into`: the
   * judged folders it may write in.
   */
  private async using<T>(policy: Policy, grants: readonly Grant[] | null, work: (s: Session, key: string) => Promise<T>, into: readonly string[] = []): Promise<T> {
    const key = this.keyOf(policy, grants, into);
    const slot = this.slot(key, policy, grants, into);
    slot.users++;
    clearTimeout(slot.idle);
    try {
      return await work(await slot.session, key);
    } finally {
      this.left(key, slot);
    }
  }

  private left(key: string, slot: Slot): void {
    if (--slot.users > 0) return;
    slot.idle = setTimeout(() => this.slots.get(key) === slot && this.end(key), IDLE_MS);
    slot.idle.unref?.();
  }

  private placesOf(policy: Policy): string {
    // An entry that cannot be told is refused when a helper is started for it.
    let seen: readonly Place[] = [];
    try {
      seen = this.deploymentSeen(deploymentLists(policy.blocked, this.d.env).deployment);
    } catch {}
    return JSON.stringify([this.d.personal(), policy.blocked, policy.heldOnly, seen]);
  }

  private keyOf(policy: Policy, grants: readonly Grant[] | null, into: readonly string[] = []): string {
    return JSON.stringify([this.placesOf(policy), grants, into]);
  }

  private slot(key: string, policy: Policy, grants: readonly Grant[] | null, into: readonly string[]): Slot {
    const was = this.slots.get(key);
    if (was && !was.live?.helper.ended) return was;
    this.end(key);
    const slot: Slot = { grants, session: this.start(policy, grants, into), live: null, users: 0 };
    this.slots.set(key, slot);
    slot.session.then(
      (s) => {
        if (this.slots.get(key) === slot) slot.live = s;
      },
      () => this.slots.get(key) === slot && this.slots.delete(key),
    );
    return slot;
  }

  /**
   * The granted places as they are now, seen by the helper that may look at the folders above them: the one that reads may
   * not. One that is gone, is another folder by the same name, or is closed now is left out.
   */
  private async grantedNow(policy: Policy, grants: readonly Grant[]): Promise<Granted[]> {
    return this.using(policy, null, async (s) => {
      const found: Granted[] = [];
      for (const grant of grants) {
        let f: HelperFile;
        try {
          f = await s.helper.open(grant.place.path, false);
        } catch (e) {
          if (e instanceof HelperError && e.code !== null) continue;
          throw new Refused(STOPPED_HELPER());
        }
        s.helper.close(f.h);
        if (this.judged(f, s) === null && !tooWide(f.finalPath, f.folder, s.now.pc) && grantFor(f, [grant]) !== null) found.push({ grant, ids: f.ids });
      }
      return found;
    });
  }

  private deploymentSeen(places: readonly Place[]): readonly Place[] {
    return this.d.deployment.seen(places.map((p) => p.path));
  }

  /**
   * Keeps the identity of each folder the deployment closes, so that a rename does not open it. The other helpers are held out
   * of these folders, so one of its own looks: it opens nothing else, and is ended before anything is read.
   */
  private async learn(places: readonly Place[], held: HeldBy, now: PcNow, lists: Lists, here: (p: string) => boolean): Promise<void> {
    const within = (p: string, closed: string): boolean => startsWith(parts(p), parts(closed));
    const always = holdFor(now.drives, now.homes, now.pc, { person: [], deployment: [] }).denied;
    const real = await Promise.all(places.map(async ({ path }) => ({ path, at: await this.d.disk.real(path) })));
    const local = real.filter(({ at }) => here(at) && !always.some((c) => within(at, c)));
    // The system is not given a folder to open that is not there.
    const there = await Promise.all(local.map(({ at }) => this.d.disk.there(at)));
    const look = local.filter((_p, i) => there[i]);
    if (look.length === 0) return;
    // A folder the person closed too is looked at: its name could change before they open it again.
    const denied = holdFor(now.drives, now.homes, now.pc, { ...lists, deployment: [] }).denied.filter((c) => here(c) && !look.some(({ at }) => within(at, c)));
    const helper = await this.d.programs.start(held === "system" ? { readOnly: [...new Set(look.map(({ at }) => plain(at)))], denied } : null);
    try {
      const seen: Place[] = [];
      for (const { path, at } of look) {
        try {
          const f = await helper.open(at, false);
          helper.close(f.h);
          if (f.folder && f.ids) seen.push({ path, id: f.ids[0]! });
        } catch (e) {
          // Gone meanwhile, or not this person's to open.
          if (!(e instanceof HelperError) || e.code === null) throw e;
        }
      }
      this.d.deployment.saw(seen);
    } finally {
      helper.stop();
    }
  }

  private async start(policy: Policy, grants: readonly Grant[] | null, into: readonly string[]): Promise<Session> {
    const granted = grants === null ? null : await this.grantedNow(policy, grants);
    let held: HeldBy;
    let now: PcNow;
    let lists: Lists;
    let deployment: ReturnType<typeof deploymentLists>;
    const unknown = say("pc.blocksUnchecked");
    try {
      deployment = deploymentLists(policy.blocked, this.d.env);
      held = await this.heldBy();
      now = await pcNow(await this.d.programs.facts(), this.d.disk, this.d.own);
      lists = {
        person: await realPlaces(this.d.personal(), this.d.disk),
        deployment: await realPlaces(deployment.deployment, this.d.disk),
        patterns: deployment.patterns ?? [],
      };
    } catch (e) {
      throw new Refused(unknown, { cause: e });
    }
    if (held === "app" && policy.heldOnly) throw new Refused(HELD_ONLY());
    // A place on a drive that is not opened at all needs no naming, and the system may wait for one that is not connected.
    const here = (p: string): boolean => now.drives.some((d) => d.root.slice(0, 2).toUpperCase() === p.slice(0, 2).toUpperCase());
    try {
      // With grants, the helper that looked at their places was started first and has learned them.
      if (grants === null) await this.learn(deployment.deployment, held, now, lists, here);
      lists = { ...lists, deployment: [...lists.deployment, ...this.deploymentSeen(deployment.deployment)] };
    } catch (e) {
      throw new Refused(unknown, { cause: e });
    }
    const places = this.placesOf(policy);
    const all = holdFor(now.drives, now.homes, now.pc, lists);
    const open = { readOnly: all.readOnly, denied: all.denied.filter(here) };
    const hold = granted === null ? open : holdForGrants(open, granted.map((g) => g.grant.place.path), into);
    try {
      // Never started unheld after a failure on a PC that can hold it: nobody would see that the hold is gone.
      const run = (): Promise<FileHelper> => this.d.programs.start(held === "system" ? hold : null);
      return { places, held, now, lists, granted, roots: open.readOnly, helper: await run(), texts: new LookTexts(run) };
    } catch (e) {
      throw new Refused(held === "system" ? NOT_HELD() : UNREAD(), { cause: e });
    }
  }
}
