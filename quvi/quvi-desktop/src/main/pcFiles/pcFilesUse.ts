// The window of what conversations may do on this PC and what is kept closed to them (PCF-I19, PCU-I14, PCF-I2), and who else
// sees a conversation (PCF-I12). The window works with the feature off too.
import { readdir } from "node:fs/promises";
import { win32 } from "node:path";
import type { VerdictReason } from "@contracts/remote";
import { errorText } from "../../core/format";
import { type About, NO_POLICY } from "../../core/pcFileArgs";
import type { Grant } from "../../core/pcGrants";
import type { Place } from "../../core/pcPlaces";
import { ASK_WAYS, type AskWay } from "../../core/pcShell";
import { worthClosing } from "../../core/pcSuggest";
import type { Thing } from "../../core/pcUse";
import { visible } from "../../core/visible";
import type { PcFilesState } from "../../shared/local";
import type { LocalWindowHandle, LocalWindowOptions } from "../localWindow";
import type { PendingCall } from "../relay/callKinds";
import type { PcFiles, Policy } from "./pcFiles";
import type { PcGrants } from "./pcGrants";
import type { PcLists } from "./pcLists";
import type { PcRecord, RecordLine } from "./pcRecord";
import { day, say } from "../../core/i18n";

const SUGGESTED = 30;
const HEAR_MS = 2_000;

export interface PcFilesUseDeps {
  files: Pick<PcFiles, "place" | "heldBy" | "stop">;
  lists: PcLists;
  grants: PcGrants;
  record: PcRecord;
  open(opts: LocalWindowOptions): LocalWindowHandle<unknown>;
  /** The system's own folder dialog; the folders chosen. */
  choose(): Promise<string[]>;
  /** The folders whose direct children are looked at for names worth closing. */
  known(): string[];
  /** Tells the server that something was closed or opened here, without its name (PCF-C6). */
  tell(act: "block" | "unblock", count: number): void;
  /** Asks the server which grants are over, and ends them here (PCF-I19). */
  hearEnded(): Promise<void>;
  /** Whether this PC's folders are read at all: elsewhere the window is of the other things alone. */
  folders?: boolean;
  /** Closes to commands what was blocked, and opens again what no longer is (main/pcUse/commandKeep.ts). */
  commands?: { blocked(): void; unblocked(place: Place): Promise<void> };
  /** What else of this PC is granted (main/pcUse/): listed and taken back here with the folders. */
  others?: {
    list(): { id: string; name: string; brief: string; note: string }[];
    withdraw(id: string): boolean;
    /** What the person may allow here for all conversations, and did not yet. */
    allowable(): Thing[];
    /** Which ones of it there are; null for what a PC has one of. */
    names(thing: Thing): Promise<string[] | null>;
    /** Only for a press in the window (PCU-I1). */
    allow(p: { thing: Thing; name: string | null; ask?: AskWay }): void;
  };
}

const ACT: Record<RecordLine["act"], string> = { get find() { return say("pcFiles.found"); }, get read() { return say("pcFiles.read"); }, get refused() { return say("pcFiles.refused"); }, get block() { return say("pcFiles.blockAdded"); }, get notBlocked() { return say("pcFiles.notBlocked"); }, get unblock() { return say("pcFiles.blockRemoved"); }, get grant() { return say("pcFiles.granted"); }, get end() { return say("pcFiles.grantEnded"); }, get left() { return say("pcFiles.declined"); }, get save() { return say("pcFiles.saved"); }, get create() { return say("pcFiles.created"); }, get move() { return say("pcFiles.moved"); }, get delete() { return say("pcFiles.trashed"); }, get restore() { return say("pcFiles.untrashed"); }, get open() { return say("pcFiles.opened"); }, get ran() { return say("pcFiles.ran"); } };


/** A grant in words, for its row. */
function noteOf(g: Grant & { title: string }): string {
  const what = [g.kind === "file" ? say("pcFiles.onlyFile") : g.subfolders ? say("pcFiles.withSub") : say("pcFiles.onlyDirect"), g.changes ? say("pcFiles.readChange") : say("pcFiles.readOnly")];
  return [...what, untilNote(g)].join(" · ");
}

/** For its row: only what is not as a grant starts out, and where it holds. */
function briefOf(g: Grant & { title: string }): string {
  return [...(g.kind === "file" || g.subfolders ? [] : [say("pcFiles.onlyDirect")]), g.changes ? say("pcFiles.readChange") : say("pcFiles.readOnly"), whereNote(g)].join(" · ");
}

/** In which conversations a grant of any kind holds, and until which day when it has one. */
export function whereNote(g: Pick<Grant, "scope" | "until"> & { title: string }): string {
  if (g.scope === "conversation") return say("pcFiles.inOne", { title: visible(g.title) || say("pcFiles.untitled") });
  return [say("pcFiles.inAll"), ...(g.until === null ? [] : [say("pcFiles.until", { until: day(g.until) })])].join(" · ");
}

/** Until when a grant of any kind holds, and since when. */
export function untilNote(g: Pick<Grant, "scope" | "until" | "at"> & { title: string }): string {
  const how = g.scope === "standing" ? (g.until === null ? say("pcFiles.standing") : say("pcFiles.until", { until: day(g.until) })) : say("pcFiles.during", { title: visible(g.title) || say("pcFiles.untitled") });
  return [how, say("pcFiles.allowedAt", { at: day(g.at) })].join(" · ");
}

export class PcFilesUse {
  private window: LocalWindowHandle<unknown> | null = null;
  /** By conversation, those the person let see what is read. */
  private readonly seenBy = new Map<string, Set<string>>();

  constructor(private readonly d: PcFilesUseDeps) {}

  /** {@link PcFileCallsDeps.viewers}. */
  viewers(c: PendingCall, about: About): VerdictReason[] {
    if (about.viewers.length === 0) return [];
    const seen = this.seenBy.get(String(c.conversation.id));
    if (about.viewers.every((v) => seen?.has(v))) return [];
    const n = about.viewers.length;
    return [{ part: say("pcFiles.people", { n }), why: say("pcFiles.viewers", { n }), source: "base" }];
  }

  /** The person approved a read in the window, which said how many see the conversation. */
  approved(c: PendingCall, about: About): void {
    const id = String(c.conversation.id);
    this.seenBy.set(id, new Set([...(this.seenBy.get(id) ?? []), ...about.viewers]));
  }

  async hearEnded(): Promise<void> {
    try {
      await this.d.hearEnded();
    } catch (e) {
      console.warn("[pc-files]", errorText(e));
    }
  }

  forgetViewers(): void {
    this.seenBy.clear();
  }

  /** Brought forward when it is open. */
  show(): void {
    if (this.window?.isOpen()) return this.window.focus();
    this.window = this.openWindow();
  }

  private openWindow(): LocalWindowHandle<unknown> {
    let suggested: string[] | null = null;
    /** What the window itself offered last: a page's word names no camera. */
    let offered: PcFilesState["asking"] = null;
    // So that a grant withdrawn in a conversation is not drawn as open; a server that does not answer keeps no window empty.
    const heard = Promise.race([this.hearEnded(), new Promise<void>((go) => setTimeout(go, HEAR_MS))]);
    const state = async (problem: string | null = null, asking: PcFilesState["asking"] = null): Promise<PcFilesState> => {
      let blocked: string[] = [];
      let grants: PcFilesState["grants"] = [];
      try {
        blocked = this.d.lists.blocked().map((p) => p.path);
        grants = this.d.grants.all().map((g) => ({ id: g.id, path: g.place.path, brief: briefOf(g), note: noteOf(g) }));
        grants.push(...(this.d.others?.list() ?? []).map((o) => ({ id: o.id, path: o.name, brief: o.brief, note: o.note })));
      } catch (e) {
        problem ??= errorText(e);
      }
      const closed = new Set(blocked.map((b) => b.toUpperCase()));
      const folders = this.d.folders !== false;
      return {
        folders,
        held: folders ? await this.d.files.heldBy().catch(() => null) : null,
        grants,
        allowable: this.d.others?.allowable() ?? [],
        asking,
        blocked,
        suggested: suggested?.filter((s) => !closed.has(s.toUpperCase())) ?? null,
        record: this.d.record.last(50).map((r) => ({ at: r.at, what: ACT[r.act] + (r.note ? ` (${r.note})` : ""), path: r.path ?? "" })),
        problem,
      };
    };
    const onRequest = async (name: string, payload: unknown): Promise<PcFilesState> => {
      const at = typeof payload === "string" ? payload : "";
      try {
        if (name === "state") await heard;
        if (name === "withdraw" && !this.d.others?.withdraw(at)) this.d.grants.withdraw({ id: at }, "person");
        if (name === "choose") await this.blockAll(await this.d.choose());
        if (name === "suggest") suggested = await this.suggestions();
        // Only what this window itself offered: a page's word is no path to act on.
        if (name === "block" && suggested?.includes(at)) await this.blockAll([at]);
        const was = name === "unblock" ? this.d.lists.blocked().filter((p) => p.path.toUpperCase() === at.toUpperCase()) : [];
        if (name === "unblock" && this.d.lists.unblock(at)) {
          this.d.record.add({ act: "unblock", path: at });
          this.d.tell("unblock", 1);
          this.d.files.stop();
          for (const p of was) await this.d.commands?.unblocked(p);
        }
        if (name === "asking") return await state(null, (offered = await this.asked(at)));
        if (name === "allow" && offered !== null) this.allow(offered, payload);
        offered = null;
        return await state();
      } catch (e) {
        return state(errorText(e));
      }
    };
    return this.d.open({ title: say("pcFiles.title"), width: 640, height: 800, over: "main-if-shown", onRequest });
  }

  private async asked(thing: string): Promise<PcFilesState["asking"]> {
    const t = this.d.others?.allowable().find((x) => x === thing);
    if (t === undefined) return null;
    const names = await this.d.others!.names(t);
    if (names?.length === 0) throw new Error(say("pcFiles.noneThere"));
    return { thing: t, names: names ?? [] };
  }

  /** The press that grants beforehand: only what the window offered, and as it offered it. */
  private allow({ thing, names }: NonNullable<PcFilesState["asking"]>, payload: unknown): void {
    const p = (payload ?? {}) as { thing?: unknown; name?: unknown; ask?: unknown };
    const name = names.find((n) => n === p.name) ?? null;
    if (p.thing !== thing || (names.length > 0 && name === null)) return;
    this.d.others!.allow({ thing, name, ...(thing === "shell" ? { ask: ASK_WAYS.find((w) => w === p.ask) ?? "risky" } : {}) });
  }

  /** Folders the person picked here: they are there, so one that cannot be opened to be known is closed by its path. */
  private async blockAll(paths: readonly string[]): Promise<void> {
    let n = 0;
    for (const p of paths) {
      const place = await this.d.files.place(p, NO_POLICY).catch(() => null);
      if (this.add(place ?? { path: p })) n++;
    }
    if (n > 0) this.d.tell("block", n);
  }

  private add(place: Place): boolean {
    if (!this.d.lists.block(place)) return false;
    // A read under way ends: what is closed now must not be read on.
    this.d.files.stop();
    this.d.record.add({ act: "block", path: place.path });
    this.d.commands?.blocked();
    return true;
  }

  /** A block asked for in a conversation; the server has its own row of the call. False: not there, or closed already. */
  async block(path: string, policy: Policy): Promise<boolean> {
    let place: Place | null;
    try {
      place = await this.d.files.place(path, policy);
    } catch (e) {
      // The helper does not start on this PC: a block must not fail for that, and the path alone closes too.
      if (!/^[a-z]:[\\/]./i.test(path)) throw e;
      place = { path: win32.normalize(path) };
    }
    if (place !== null && this.add(place)) return true;
    // The conversation may not be told, so the person finds it here.
    this.d.record.add({ act: "notBlocked", path });
    return false;
  }

  private async suggestions(): Promise<string[]> {
    const found: string[] = [];
    for (const at of this.d.known()) {
      const inside = await readdir(at, { withFileTypes: true }).catch(() => []);
      for (const e of inside) if (e.isDirectory() && worthClosing(e.name)) found.push(win32.join(at, e.name));
    }
    return found.slice(0, SUGGESTED);
  }
}
