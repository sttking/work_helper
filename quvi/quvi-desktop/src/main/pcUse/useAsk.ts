// The window that asks whether a conversation may use things of this PC, and until when (PCU-I1): the same for every kind of thing,
// and one window when a piece of work needs several, as looking at the screen with the mouse and the keyboard does.
import type { About, PolicyArgs } from "../../core/pcFileArgs";
import type { Thing, UseGrant } from "../../core/pcUse";
import { say } from "../../core/i18n";
import { type AskRules, waysOf } from "../../core/pcShell";
import { visible } from "../../core/visible";
import type { PcUseGrantInput } from "../../shared/local";
import type { LocalWindowHandle, LocalWindowOptions } from "../localWindow";
import { type PendingCall, Refused, RefusedByPerson } from "../relay/callKinds";
import type { UseGrants } from "./useGrants";

export interface UseAskDeps {
  grants: UseGrants;
  open(input: PcUseGrantInput, opts: LocalWindowOptions): LocalWindowHandle<unknown>;
  granted(c: PendingCall, g: UseGrant): void;
  /** Whether places of this PC can be blocked at all. */
  blocks?: boolean;
  /** Whether the call is still wanted when its turn comes. Absent: it is. */
  waits?(c: PendingCall): Promise<boolean>;
}

/** One thing a piece of work needs. */
export interface Want {
  thing: Thing;
  /** The ones there are, for the person to pick from; null for what a PC has one of, such as the keyboard. */
  names: readonly string[] | null;
  /** The one the work names, if it names one. */
  name: string | null;
}

export interface Because {
  why: string;
  said: string | null;
  about: About;
  policy: PolicyArgs;
  /** For the command line: which commands the person may have asked about. */
  asks?: AskRules;
  /** For the screen: whether windows that show a blocked place are left alone (PCU-I13). */
  closed?: { places: boolean };
}

export class UseAsk {
  /** One window at a time: what one grants, the next need not ask. */
  private chain: Promise<unknown> = Promise.resolve();

  constructor(private readonly d: UseAskDeps) {}

  /** The grants for `wants`, in their order. The person is asked once for all that is missing. Throws {@link RefusedByPerson} when one is not given. */
  ask(c: PendingCall, wants: readonly Want[], b: Because): Promise<UseGrant[]> {
    const turn = this.chain.then(async () => {
      const missing = wants.filter((w) => this.has(c, w, b.policy) === null);
      if (missing.length > 0 && this.d.waits && !(await this.d.waits(c))) throw new Refused(say("use.over"));
      if (missing.length > 0) await this.put(c, missing, b);
      return wants.map((w) => {
        const g = this.has(c, w, b.policy);
        if (g === null) throw new RefusedByPerson(say("use.refused"));
        return g;
      });
    });
    this.chain = turn.catch(() => undefined);
    return turn;
  }

  private has(c: PendingCall, w: Want, policy: PolicyArgs): UseGrant | null {
    const fits = (g: UseGrant): boolean => (w.name !== null ? g.name === w.name : w.names === null ? g.name === null : g.name !== null && w.names.includes(g.name));
    return this.d.grants.of(w.thing, String(c.conversation.id), policy.grant).find(fits) ?? null;
  }

  private async put(c: PendingCall, wants: readonly Want[], b: Because): Promise<void> {
    const left = Date.parse(c.expiresAt) - Date.now();
    if (left <= 0) throw new RefusedByPerson(say("use.refused"));
    const rules = b.policy.grant;
    const title = c.conversation.title ?? "";
    const h = this.d.open(
      {
        things: wants.map((w) => ({ thing: w.thing, names: w.names === null ? [] : [...w.names], picked: w.name ?? w.names?.[0] ?? null })),
        why: visible(b.why),
        said: b.said === null ? null : visible(b.said),
        conversation: visible(title),
        server: visible(b.about.server),
        model: visible(b.about.model),
        viewers: b.about.viewers.length,
        scope: rules.scope,
        standingAllowed: rules.standingAllowed,
        standingDays: rules.standingDays,
        asks: b.asks === undefined ? null : { first: b.asks.ask, ways: waysOf(b.asks) },
        keepsBlocked: this.d.blocks ? (b.asks?.blocked ?? b.closed?.places ?? null) : null,
      },
      { title: say("use.askTitle"), over: "panel" },
    );
    const expiry = setTimeout(() => h.close(), left);
    const answer = (await h.result) as { picked?: unknown; scope?: unknown; ask?: unknown } | null;
    clearTimeout(expiry);
    const picked: unknown[] = Array.isArray(answer?.picked) ? answer.picked : [];
    // Only what the window itself showed: a page's word names nothing.
    const given = wants.flatMap((w, n): { w: Want; name: string | null }[] => (w.names === null ? (picked[n] === null ? [{ w, name: null }] : []) : w.names.filter((name) => name === picked[n]).map((name) => ({ w, name }))));
    if (given.length !== wants.length) throw new RefusedByPerson(say("use.refused"));
    const ask = b.asks && (waysOf(b.asks).find((x) => x === answer?.ask) ?? b.asks.ask);
    for (const { w, name } of given) {
      const g = this.d.grants.add({ ...(w.thing === "shell" && ask ? { ask } : {}), thing: w.thing, name, scope: answer?.scope === "standing" ? "standing" : "conversation", conversation: String(c.conversation.id), title }, rules);
      this.d.granted(c, g);
    }
  }
}
