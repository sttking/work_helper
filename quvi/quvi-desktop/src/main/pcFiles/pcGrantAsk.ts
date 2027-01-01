// The window that asks the person to open a place of this PC to a piece of work (PCF-I18 to PCF-I21). What is offered is picked
// here and stands in the window only: the conversation is told the places granted, or one sentence that says none was.
import { visible } from "../../core/visible";
import type { AskArgs } from "../../core/pcFileArgs";
import { type Grant, tooWide } from "../../core/pcGrants";
import { type Hit, knownNamed, type Offer, offers, offerWords } from "../../core/pcOffer";
import { parts, type ThisPc } from "../../core/pcPlaces";
import type { PcGrantInput, PcGrantOffer, PcGrantState } from "../../shared/local";
import type { LocalWindowHandle, LocalWindowOptions } from "../localWindow";
import { type PendingCall, Refused, RefusedByPerson } from "../relay/callKinds";
import type { PcFiles, Policy, Seen } from "./pcFiles";
import type { PcGrants } from "./pcGrants";
import { say } from "../../core/i18n";

/** Never whether there was anything to offer (PCF-I20). */
export const NONE_GRANTED = (): string => say("grant.refused");
export const NOT_FOR_CHANGES = (): string => say("grant.changeRefused");
const samePlace = (a: string, b: string): boolean => parts(a).join("\\") === parts(b).join("\\");
const SHOWN = 3;
const HEAR_MS = 5_000;

const WHY_NOT: Record<Exclude<Seen["why"], null>, string> = {
  get gone() { return say("grant.unseen"); },
  get closed() { return say("grant.blocked"); },
  get wide() { return say("grant.tooWide"); },
  get network() { return say("grant.network"); },
};

export interface PcGrantAskDeps {
  files: Pick<PcFiles, "seen" | "hits">;
  grants: PcGrants;
  open(input: PcGrantInput, opts: LocalWindowOptions): LocalWindowHandle<unknown>;
  /** The system's own dialog; the places chosen. */
  choose(kind: "folder" | "file"): Promise<string[]>;
  /** This PC's own list of recent documents. */
  recent(): Promise<Hit[]>;
  /** Ends here the grants the server says are over. */
  hearEnded(): Promise<void>;
  /** The person granted it, in a window that said how many see the conversation. */
  granted(c: PendingCall, a: AskArgs, g: Grant): void;
}

export class PcGrantAsk {
  /** One window at a time: what one grants, the next need not ask. */
  private chain: Promise<unknown> = Promise.resolve();

  constructor(private readonly d: PcGrantAskDeps) {}

  /** The places the person granted. Throws {@link RefusedByPerson} when none was. */
  ask(c: PendingCall, a: AskArgs): Promise<Grant[]> {
    const turn = this.chain.then(() => this.put(c, a));
    this.chain = turn.catch(() => undefined);
    return turn;
  }

  /** Asks for changes in a place that is granted for reading (PCF-I19). Throws {@link RefusedByPerson} when the answer is no. */
  forChanges(c: PendingCall, a: AskArgs, reading: Grant): Promise<Grant[]> {
    const turn = this.chain.then(() => {
      const now = this.d.grants.of(String(c.conversation.id), a.policy.grant).find((g) => g.changes && samePlace(g.place.path, reading.place.path));
      return now ? [now] : this.put(c, a, reading);
    });
    this.chain = turn.catch(() => undefined);
    return turn;
  }

  private async put(c: PendingCall, a: AskArgs, reading: Grant | null = null): Promise<Grant[]> {
    const none = reading ? NOT_FOR_CHANGES() : NONE_GRANTED();
    const left = Date.parse(c.expiresAt) - Date.now();
    if (left <= 0) throw new RefusedByPerson(none);
    const conversation = String(c.conversation.id);
    const rules = a.policy.grant;
    // One withdrawn in a conversation would hide its place from the offers, and files would go on being read by it, which the
    // server refuses, beside the one granted now.
    const heard = this.d.hearEnded().catch((e: unknown) => console.warn("[pc-files]", (e as Error).message));
    // A server that does not answer keeps no window from opening.
    await Promise.race([heard, new Promise((go) => setTimeout(go, HEAR_MS))]);
    const shown: PcGrantOffer[] = reading ? [{ path: reading.place.path, kind: reading.kind, why: "reading", third: false }] : await this.offers(a, conversation);
    const places = new Map(shown.map((o) => [o.path, o]));
    const state = (problem: string | null, added: string[] = []): PcGrantState => ({ offers: [...places.values()], added, problem });
    const h = this.d.open(
      {
        look: visible(a.look),
        why: visible(a.why),
        said: a.said === null ? null : visible(a.said),
        conversation: visible(c.conversation.title ?? ""),
        server: visible(a.about.server),
        model: visible(a.about.model),
        viewers: a.about.viewers.length,
        changes: a.changes,
        want: a.want,
        offers: shown,
        scope: reading?.scope ?? rules.scope,
        subfolders: reading?.subfolders ?? rules.subfolders,
        standingAllowed: rules.standingAllowed,
        standingDays: rules.standingDays,
      },
      {
        title: say("grant.title"),
        over: "panel",
        onRequest: async (name): Promise<PcGrantState> => {
          if (name !== "folder" && name !== "file") return state(null);
          let problem: string | null = null;
          const added: string[] = [];
          for (const p of await this.d.choose(name)) {
            const seen = await this.d.files.seen(p, a.policy).catch((e: unknown): Seen | string => (e instanceof Refused ? e.message : WHY_NOT.gone));
            if (typeof seen === "string") problem = seen;
            else if (seen.why !== null) problem = WHY_NOT[seen.why];
            else {
              const was = places.get(seen.path);
              places.set(seen.path, was ?? { path: seen.path, kind: seen.folder ? "folder" : "file", why: "chosen", third: this.d.grants.thirdTime(seen.path) });
              added.push(seen.path);
            }
          }
          return state(problem, added);
        },
      },
    );
    const expiry = setTimeout(() => h.close(), left);
    const answer = (await h.result) as { places?: unknown; subfolders?: unknown; scope?: unknown } | null;
    clearTimeout(expiry);
    if (shown.some((o) => o.third)) this.d.grants.offeredStanding(shown.filter((o) => o.third).map((o) => o.path));
    // Only what the window itself showed: a page's word is no path to act on.
    const picked = (Array.isArray(answer?.places) ? answer.places : []).flatMap((p) => places.get(p as string) ?? []);
    const granted: Grant[] = [];
    for (const o of picked) {
      const g = await this.grant(c, a, o, answer!.subfolders !== false, answer!.scope === "standing" ? "standing" : "conversation").catch((e) => {
        console.warn("[pc-files] a place was not granted:", (e as Error).message);
        return null;
      });
      if (g) granted.push(g);
    }
    if (!reading) this.d.grants.decline(conversation, shown.filter((o) => !picked.includes(o)).map((o) => o.path));
    if (granted.length === 0) throw new RefusedByPerson(none);
    return granted;
  }

  private async grant(c: PendingCall, a: AskArgs, o: PcGrantOffer, subfolders: boolean, scope: "conversation" | "standing"): Promise<Grant | null> {
    // Looked at again: the window may have stood open for minutes.
    const seen = await this.d.files.seen(o.path, a.policy);
    if (seen.why !== null || seen.folder !== (o.kind === "folder")) return null;
    const id = seen.ids?.[seen.folder ? 0 : 1];
    const g = this.d.grants.add(
      {
        place: { path: seen.path, ...(id !== undefined ? { id } : {}) },
        kind: o.kind,
        subfolders: seen.folder && subfolders,
        scope,
        changes: a.changes,
        conversation: String(c.conversation.id),
        title: c.conversation.title ?? "",
      },
      a.policy.grant,
    );
    this.d.granted(c, a, g);
    return g;
  }

  /** At most three, each opened and judged first; none that this conversation has already or the person left out before. */
  private async offers(a: AskArgs, conversation: string): Promise<PcGrantOffer[]> {
    const words = offerWords(a.look);
    const named = knownNamed(a.look);
    if (words.length === 0 && named.length === 0) return [];
    let found: { hits: Hit[]; now: { desktop: string | null; documents: string | null; downloads: string | null; pc: ThisPc } };
    try {
      found = await this.d.files.hits(words, a.policy);
    } catch (e) {
      // A PC on which nothing may be used says so to the conversation; there is nothing to grant then.
      if (e instanceof Refused) throw e;
      return [];
    }
    const { now } = found;
    const wide = [now.desktop, now.documents, now.downloads, now.pc.home].filter((p): p is string => p !== null);
    const all = offers({
      words,
      hits: found.hits,
      recent: await this.d.recent().catch(() => []),
      before: this.d.grants.before(),
      named: named.flatMap((k) => now[k] ?? []),
      wide,
      want: a.want,
      now: Date.now(),
    });
    const has = this.d.grants.of(conversation, a.policy.grant);
    const saidKnown = knownNamed(a.said ?? "").flatMap((k) => now[k] ?? []);
    const shown: PcGrantOffer[] = [];
    // Each is opened to be judged; past a few that may not be granted the person is better served by the dialog.
    for (const o of all.slice(0, 12)) {
      if (shown.length === SHOWN) break;
      if (tooWide(o.path, o.kind === "folder", now.pc)) continue;
      const seen = await this.look(o, a.policy);
      if (seen === null || shown.some((x) => x.path === seen)) continue;
      const granted = has.some((g) => samePlace(g.place.path, seen) && (g.changes || !a.changes));
      // A known folder has another name on the disk than the one it is called by, and may lead elsewhere.
      const said = saidKnown.some((p) => samePlace(p, o.path) || samePlace(p, seen)) || this.saidNow(seen, a.said);
      if (granted || (this.d.grants.declined(conversation, seen) && !said)) continue;
      shown.push({ path: seen, kind: o.kind, why: o.why, third: this.d.grants.thirdTime(seen) });
    }
    return shown;
  }

  private async look(o: Offer, policy: Policy): Promise<string | null> {
    const seen = await this.d.files.seen(o.path, policy, false).catch(() => null);
    return seen !== null && seen.why === null && seen.folder === (o.kind === "folder") ? seen.path : null;
  }

  /** The person says its name on the disk now, though they left it out before (PCF-I21). */
  private saidNow(path: string, said: string | null): boolean {
    const name = parts(path).at(-1)!;
    return said !== null && said.normalize("NFC").toUpperCase().includes(name.normalize("NFC"));
  }
}
