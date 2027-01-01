// The grants of what is no file (PCU-I1), kept in the app's own data folder as those of folders are (main/pcFiles/pcGrants.ts),
// and ended by the same: the person, a conversation's word, time, the deployment's rules, the conversation's end.
import { randomBytes } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { type GrantRules, overWhy, type Scope, untilOf } from "../../core/pcGrants";
import { type Thing, THINGS, type UseGrant } from "../../core/pcUse";
import { Refused } from "../relay/callKinds";
import { say } from "../../core/i18n";
import { ASK_WAYS, type AskWay } from "../../core/pcShell";
import type { Over } from "../pcFiles/pcGrants";

/** `who`: the server and the person it was granted to. */
type Kept = UseGrant & { who: string; title: string };

export interface UseGrantsDeps {
  file: string;
  /** Null while nobody is known to be signed in: then there is no grant to use and none can be made. */
  who(): string | null;
  ended(g: UseGrant, why: Over): void;
  now?(): number;
}

export class UseGrants {
  private kept: Kept[] | null = null;

  constructor(private readonly d: UseGrantsDeps) {}

  private now(): number {
    return (this.d.now ?? Date.now)();
  }

  /** A list that is missing or broken opens nothing: the person is asked again. */
  private read(): Kept[] {
    if (this.kept) return this.kept;
    let found: unknown = [];
    try {
      found = JSON.parse(fs.readFileSync(this.d.file, "utf8"));
    } catch (e) {
      if ((e as NodeJS.ErrnoException).code !== "ENOENT") console.warn("[pc-use] the list of grants could not be read and starts anew:", (e as Error).message);
    }
    const good = (g: Kept): boolean =>
      typeof g?.id === "string" && THINGS.includes(g.thing) && (g.name === null || typeof g.name === "string") && typeof g.who === "string" && typeof g.at === "number" &&
      (g.until === null || typeof g.until === "number") && (g.ask === undefined || ASK_WAYS.includes(g.ask)) && (g.scope === "standing" ? g.conversation === null : g.scope === "conversation" && typeof g.conversation === "string");
    return (this.kept = Array.isArray(found) ? (found as Kept[]).filter(good) : []);
  }

  private write(next: Kept[]): void {
    fs.mkdirSync(path.dirname(this.d.file), { recursive: true });
    const tmp = this.d.file + ".tmp";
    fs.writeFileSync(tmp, JSON.stringify(next), { mode: 0o600, flush: true });
    fs.renameSync(tmp, this.d.file);
    this.kept = next;
  }

  private end(why: (g: Kept) => Over | null): UseGrant[] {
    const who = this.d.who();
    const over = this.read().flatMap((g) => {
      const w = g.who === who ? why(g) : null;
      return w ? [{ g, w }] : [];
    });
    if (over.length === 0) return [];
    this.write(this.read().filter((g) => !over.some((o) => o.g === g)));
    for (const { g, w } of over) this.d.ended(g, w);
    return over.map((o) => o.g);
  }

  /** What the conversation may use now. The rules come with each call and end what they no longer allow. */
  of(thing: Thing, conversation: string, rules: GrantRules): UseGrant[] {
    this.end((g) => overWhy(g, rules, this.now()));
    return this.all().filter((g) => g.thing === thing && (g.scope === "standing" || g.conversation === conversation));
  }

  all(): (UseGrant & { title: string })[] {
    const who = this.d.who();
    return this.read().filter((g) => g.who === who && (g.until === null || this.now() < g.until));
  }

  holds(id: string): boolean {
    return this.all().some((g) => g.id === id);
  }

  /** Only for a press in the app's window. */
  add(p: { thing: Thing; name: string | null; scope: Scope; conversation: string; title: string; ask?: AskWay }, rules: GrantRules): UseGrant {
    const who = this.d.who();
    if (who === null) throw new Refused(say("use.noPerson"));
    if (p.scope === "standing" && !rules.standingAllowed) throw new Refused(say("use.noStanding"));
    const at = this.now();
    const g: Kept = {
      ...p, id: `${p.thing}-${randomBytes(6).toString("hex")}`, conversation: p.scope === "standing" ? null : p.conversation, at, until: untilOf(p.scope, rules, at), who,
    };
    this.write([...this.read(), g]);
    return g;
  }

  /** One as it stands now. */
  one(id: string): UseGrant | null {
    return this.all().find((g) => g.id === id) ?? null;
  }

  /** Only for a press in the app's window. */
  askBy(id: string, ask: AskWay): void {
    if (this.holds(id)) this.write(this.read().map((g) => (g.id === id ? { ...g, ask } : g)));
  }

  /** Those of `name`, or of every one, that the conversation could use. */
  withdrawIn(thing: Thing, conversation: string, name: string | null): UseGrant[] {
    return this.end((g) => (g.thing === thing && (name === null || g.name === name) && (g.conversation === null || g.conversation === conversation) ? "asked" : null));
  }

  withdraw(id: string): boolean {
    return this.end((g) => (g.id === id ? "person" : null)).length > 0;
  }

  conversations(): string[] {
    return [...new Set(this.all().flatMap((g) => (g.conversation === null ? [] : [g.conversation])))];
  }

  /** What the server says is over: conversations that are gone, and grants withdrawn in a conversation. */
  over(gone: readonly string[], withdrawn: readonly string[]): void {
    this.end((g) => (withdrawn.includes(g.id) ? "asked" : g.conversation !== null && gone.includes(g.conversation) ? "gone" : null));
  }
}
