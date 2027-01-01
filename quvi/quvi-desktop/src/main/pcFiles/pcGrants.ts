// The grants of this PC (PCF-I18, PCF-I19), kept in the app's own data folder, which no file action reaches (PCF-I3). They
// are never sent; the server is told a grant's id and, to the conversation it was made in, its place.
import { randomBytes } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { type Grant, type GrantRules, overWhy, type Scope, untilOf } from "../../core/pcGrants";
import { parts, type Place } from "../../core/pcPlaces";
import { Refused } from "../relay/callKinds";
import { say } from "../../core/i18n";

type Kept = Grant & {
  /** The server and the person it was granted to: another one signed in on this PC has none of it. */
  who: string;
  title: string;
};

interface File {
  grants: Kept[];
  /** How often each place was granted, and whether a standing grant was offered for it once (PCF-I21). */
  given: { who: string; path: string; times: number; offered: boolean }[];
  /** By conversation, the places offered there and not granted (PCF-I21). */
  declined: { who: string; conversation: string; paths: string[] }[];
}

export type Over = "person" | "asked" | "expired" | "deployment" | "gone";

export interface PcGrantsDeps {
  file: string;
  /** Null while nobody is known to be signed in: then there is no grant to use and none can be made. */
  who(): string | null;
  /** A grant ended: what is under way by it stops, and it is told. */
  ended(g: Grant, why: Over): void;
  /** A new grant for the same place took its place: the server's copy of the former is over too. */
  replaced?(g: Grant): void;
  now?(): number;
}

const GIVEN = 200;
const DECLINED = 200;
const key = (p: string): string => parts(p).join("\\");
const UNREADABLE = (): string => say("grant.listUnread");

export class PcGrants {
  private kept: File | null = null;

  constructor(private readonly d: PcGrantsDeps) {}

  private now(): number {
    return (this.d.now ?? Date.now)();
  }

  private read(): File {
    if (this.kept) return this.kept;
    let text: string;
    try {
      text = fs.readFileSync(this.d.file, "utf8");
    } catch (e) {
      if ((e as NodeJS.ErrnoException).code === "ENOENT") return (this.kept = { grants: [], given: [], declined: [] });
      throw new Refused(UNREADABLE(), { cause: e });
    }
    try {
      const f = JSON.parse(text) as File;
      const good = (g: Kept): boolean => typeof g.id === "string" && typeof g.place.path === "string" && typeof g.who === "string" && (g.scope === "standing" || typeof g.conversation === "string");
      if (!f.grants.every(good) || !Array.isArray(f.given) || !Array.isArray(f.declined)) throw new Error("not a list of grants");
      return (this.kept = f);
    } catch {
      // Unlike the blocked places, a list that is broken may be taken as empty: nothing is open by it, and the person is asked again.
      console.warn("[pc-files] the list of grants was broken and starts anew");
      return (this.kept = { grants: [], given: [], declined: [] });
    }
  }

  private write(next: File): void {
    fs.mkdirSync(path.dirname(this.d.file), { recursive: true });
    const tmp = this.d.file + ".tmp";
    fs.writeFileSync(tmp, JSON.stringify(next), { mode: 0o600, flush: true });
    fs.renameSync(tmp, this.d.file);
    this.kept = next;
  }

  /** Ends the grants `why` gives a reason for. */
  private end(why: (g: Kept) => Over | null): Grant[] {
    const f = this.read();
    const over = f.grants.flatMap((g) => {
      const w = why(g);
      return w ? [{ g, w }] : [];
    });
    if (over.length === 0) return [];
    this.write({ ...f, grants: f.grants.filter((g) => !over.some((o) => o.g === g)) });
    for (const { g, w } of over) this.d.ended(g, w);
    return over.map((o) => o.g);
  }

  /** What the conversation may use now. The rules come with each call and end what they no longer allow (PCF-C5). */
  of(conversation: string, rules: GrantRules): Grant[] {
    const who = this.d.who();
    if (who === null) return [];
    this.end((g) => (g.who === who ? overWhy(g, rules, this.now()) : null));
    return this.read().grants.filter((g) => g.who === who && (g.scope === "standing" || g.conversation === conversation));
  }

  /** Whether it still stands: asked again between the parts of a read. */
  holds(id: string): boolean {
    const g = this.read().grants.find((x) => x.id === id);
    return g !== undefined && g.who === this.d.who() && (g.until === null || this.now() < g.until);
  }

  all(): (Grant & { title: string })[] {
    const who = this.d.who();
    return this.read().grants.filter((g) => g.who === who && (g.until === null || this.now() < g.until));
  }

  /** Only for a press in the app's window (PCF-I18). One for the same place, conversation and use takes the place of the former. */
  add(p: { place: Place; kind: Grant["kind"]; subfolders: boolean; scope: Scope; changes: boolean; conversation: string; title: string }, rules: GrantRules): Grant {
    const who = this.d.who();
    if (who === null) throw new Refused(say("grant.noPerson"));
    if (p.scope === "standing" && !rules.standingAllowed) throw new Refused(say("grant.noStanding"));
    const f = this.read();
    const at = this.now();
    const conversation = p.scope === "standing" ? null : p.conversation;
    const g: Kept = { ...p, id: `g-${randomBytes(6).toString("hex")}`, conversation, at, until: untilOf(p.scope, rules, at), who };
    const same = (x: Kept): boolean => x.who === who && x.conversation === conversation && x.kind === p.kind && key(x.place.path) === key(p.place.path);
    const was = f.given.find((x) => x.who === who && key(x.path) === key(p.place.path));
    const given = [{ who, path: p.place.path, times: (was?.times ?? 0) + 1, offered: was?.offered ?? false }, ...f.given.filter((x) => x !== was)];
    this.write({ ...f, grants: [...f.grants.filter((x) => !same(x)), g], given: given.slice(0, GIVEN) });
    for (const x of f.grants.filter(same)) this.d.replaced?.(x);
    return g;
  }

  withdraw(by: { id: string } | { path: string }, why: "person" | "asked"): Grant[] {
    const who = this.d.who();
    return this.end((g) => (g.who === who && ("id" in by ? g.id === by.id : key(g.place.path) === key(by.path)) ? why : null));
  }

  /** The conversations grants are kept for, to ask the server which of them are gone. */
  conversations(): string[] {
    return [...new Set(this.all().flatMap((g) => (g.conversation === null ? [] : [g.conversation])))];
  }

  gone(conversations: readonly string[]): void {
    const who = this.d.who();
    this.end((g) => (g.who === who && g.conversation !== null && conversations.includes(g.conversation) ? "gone" : null));
  }

  /** Those the server says the person withdrew in a conversation (BND-A3). */
  withdrawn(ids: readonly string[]): void {
    const who = this.d.who();
    this.end((g) => (g.who === who && ids.includes(g.id) ? "asked" : null));
  }

  /** Places granted before, the latest first. */
  before(): string[] {
    const who = this.d.who();
    return this.read().given.filter((x) => x.who === who).map((x) => x.path);
  }

  /** Whether the window offers once to keep it open: at the third grant of the place (PCF-I21). */
  thirdTime(at: string): boolean {
    const who = this.d.who();
    const x = this.read().given.find((g) => g.who === who && key(g.path) === key(at));
    return x !== undefined && x.times >= 2 && !x.offered;
  }

  offeredStanding(at: readonly string[]): void {
    const who = this.d.who();
    const keys = at.map(key);
    const f = this.read();
    this.write({ ...f, given: f.given.map((x) => (x.who === who && keys.includes(key(x.path)) ? { ...x, offered: true } : x)) });
  }

  decline(conversation: string, paths: readonly string[]): void {
    const who = this.d.who();
    if (who === null || paths.length === 0) return;
    const f = this.read();
    const is = (x: { who: string; conversation: string }): boolean => x.who === who && x.conversation === conversation;
    const all = [...new Set([...(f.declined.find(is)?.paths ?? []), ...paths])];
    this.write({ ...f, declined: [...f.declined.filter((x) => !is(x)), { who, conversation, paths: all }].slice(-DECLINED) });
  }

  declined(conversation: string, at: string): boolean {
    const who = this.d.who();
    return this.read().declined.some((x) => x.who === who && x.conversation === conversation && x.paths.some((p) => key(p) === key(at)));
  }
}
