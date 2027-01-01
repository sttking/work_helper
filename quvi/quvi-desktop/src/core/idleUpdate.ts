// When the app may restart by itself into a version it has received (ADR vk3t9e, a7edte, n8wq3c): only while nothing the person
// or a conversation has open would end with it, and nobody is looking at the app - away from the PC, or in another program. The app
// sits in the tray and is hardly ever quit, so an update that waited for a quit would never come. Pure: main/updates.ts asks the PC,
// main/restartKeep.ts keeps the file.
import { type Drafts, parseDrafts } from "./drafts";
import { say } from "./i18n";

/** 10 minutes without a key or a pointer (CTO, quvi#12130) — the person is away, not reading. */
export const IDLE_SEC = 10 * 60;
/**
 * Whether the app restarts by itself on this platform. Not on macOS: each version is a new ad-hoc identity there, so the keychain
 * may ask before the new one reads what the last kept, and that question stops the start until somebody answers it.
 */
export function restartsByItself(platform: string): boolean {
  return platform !== "darwin";
}

/**
 * How long a server connection kept for a conversation holds a restart back after its last call. The next call connects again by
 * itself, but a Tier-1 box then asks its person, who is away: an agent between two commands must not run into that.
 */
export const KEPT_QUIET_MS = 5 * 60 * 1000;

/** How often a received version looks whether it may go in. */
export const LOOK_EVERY_MS = 60 * 1000;

/** A screen locked this long: the person left, and is not just unlocking a PC they woke. */
export const LOCKED_SEC = 60;
/** Without the app in front, or without any input: the person is not in the middle of something here. */
export const ASIDE_SEC = 2 * 60;
/** Past this the day the person was promised is nearly over: a short pause is enough, with the app in front too. */
export const LATE_MS = 20 * 60 * 60 * 1000;
/** How long new calls are left with the server while those running here end. A call waits there for ten minutes. */
export const HOLD_MS = 60 * 1000;
/** Calls that did not end meanwhile are long ones: how long until new calls are held again. */
export const HOLD_AGAIN_MS = 15 * 60 * 1000;

/** How a version may go in at this moment. */
export interface Chance {
  /** A connection a call used just now holds it back: whoever would answer a new sign-in on it is not there. */
  minds: boolean;
}

/** What is known of the person at one look, in seconds: without input, with the screen locked, with no window of the app in front. */
export interface Presence {
  idle: number;
  locked: number;
  aside: number;
}

/** Whether a version that has waited `waited` ms may go in with the person where they are; null when they would notice. */
export function chance(p: Presence, waited: number): Chance | null {
  const late = waited >= LATE_MS;
  if (p.idle >= IDLE_SEC || p.locked >= LOCKED_SEC) return { minds: !late };
  if (p.aside >= ASIDE_SEC || (late && p.idle >= ASIDE_SEC)) return { minds: false };
  return null;
}
/** Three missed looks: the PC slept, whatever the wake event says. */
const SLEPT_MS = 3 * LOOK_EVERY_MS;

/**
 * How long the person has been away. The OS counts a sleep as time without input, so opening the lid would read as hours
 * away and the app would restart under the person who just sat down: the count starts again at a wake.
 */
export class IdleClock {
  private wokeAt = -Infinity;
  private lookedAt: number | null = null;
  private lockedAt: number | null = null;
  private asideAt: number | null = null;

  constructor(
    private readonly systemIdleSec: () => number,
    private readonly now: () => number = Date.now,
  ) {}

  woke(): void {
    this.wokeAt = this.now();
  }

  /** Called every {@link LOOK_EVERY_MS} — a longer gap is a sleep. */
  look(): number {
    const t = this.now();
    if (this.lookedAt !== null && t - this.lookedAt > SLEPT_MS) this.wokeAt = t;
    this.lookedAt = t;
    return this.idleSec();
  }

  idleSec(): number {
    return Math.min(this.systemIdleSec(), (this.now() - this.wokeAt) / 1000);
  }

  /** The screen was locked, or unlocked. */
  locks(locked: boolean): void {
    this.lockedAt = locked ? this.now() : null;
  }

  /** A window of the app came to the front, or none is there any more. */
  front(inFront: boolean): void {
    if (inFront) this.asideAt = null;
    else this.asideAt ??= this.now();
  }

  presence(): Presence {
    const since = (at: number | null) => (at === null ? 0 : (this.now() - Math.max(at, this.wokeAt)) / 1000);
    return { idle: this.idleSec(), locked: since(this.lockedAt), aside: since(this.asideAt) };
  }
}

/** What is open now that a restart would end. */
export interface OpenNow {
  /** Agent calls running here, or waiting for this person's answer. */
  calls: number;
  /** Terminals and file transfers of 서버's work space. */
  terminals: number;
  transfers: number;
  /** Connections to servers kept for conversations that a call used within {@link KEPT_QUIET_MS}: a quiet one is no loss. */
  kept: number;
  /** Those a conversation has open through this PC: whether a command waits on a silent one cannot be seen. */
  throughPc: number;
  downloads: number;
  /** Secret values conversations hold — in memory only, so a restart loses them. */
  secrets: number;
  /** One of the app's own windows waits for an answer. */
  windows: number;
  /** A page holds text not sent or saved — or did not say. */
  unsent: boolean;
  /** Some of that text stands in a conversation's input, which comes back after the restart (core/drafts.ts). */
  drafts?: boolean;
  /** A page plays sound: the person listens. */
  sound: boolean;
  /** What an extension holds, in words. */
  extension: readonly string[];
}

/** Text that may be in a conversation's input only, or in other places too: the page does not say which. */
export const UNSENT_WITH_DRAFTS = (): string => say("idle.draft");

/** Each thing a restart would end, in the words the person is asked with; empty when nothing would. */
export function endsWithRestart(o: OpenNow): string[] {
  const out: string[] = [];
  if (o.calls > 0) out.push(say("idle.calls", { calls: o.calls }));
  if (o.terminals > 0) out.push(say("idle.terminals", { terminals: o.terminals }));
  if (o.transfers > 0) out.push(say("idle.transfers", { transfers: o.transfers }));
  if (o.kept > 0) out.push(say("idle.kept", { kept: o.kept }));
  if (o.throughPc > 0) out.push(say("idle.throughPc", { throughPc: o.throughPc }));
  if (o.downloads > 0) out.push(say("idle.downloads", { downloads: o.downloads }));
  if (o.secrets > 0) out.push(say("idle.secrets", { secrets: o.secrets }));
  if (o.windows > 0) out.push(say("idle.dialog"));
  if (o.unsent) out.push(o.drafts ? UNSENT_WITH_DRAFTS() : say("idle.unsent"));
  if (o.sound) out.push(say("idle.sound"));
  return [...out, ...o.extension];
}

/** Where a window was. */
export interface Bounds {
  x: number;
  y: number;
  width: number;
  height: number;
}

/** How the app looked, for the next start to look the same. */
export interface View {
  state: "shown" | "minimized" | "hidden";
  maximized: boolean;
  bounds: Bounds;
  url: string;
  /** The other console windows. */
  windows: { url: string; bounds: Bounds; drafts?: Drafts }[];
  /** What stood unsent in the main window's page. */
  drafts?: Drafts;
}

export interface Kept {
  /** The version being installed. */
  to: string;
  at: number;
  /** The person pressed [업데이트하고 다시 시작] — else the app restarted by itself, and comes back without taking the focus. */
  asked: boolean;
  view: View;
  /** The sign-in session's cookie, which the window's jar forgets when the app ends: an update must not sign the person out. */
  session: string | null;
}

/** Past this a start is the person's own, not the end of an update that failed or took its time. */
const FRESH_MS = 30 * 60 * 1000;

/**
 * What the last run left, read once at the start. `kept`: this start ends that restart. `failed`: the version that was to be
 * installed and is not running — it is not tried by itself again, or a broken installer would restart the app every ten minutes.
 */
export function readKept(raw: string | null, running: string, now: number): { kept: Kept | null; failed: string | null } {
  const k = parseKept(raw);
  if (k === null) return { kept: null, failed: null };
  const age = now - k.at;
  return { kept: age >= 0 && age <= FRESH_MS ? k : null, failed: k.to === running ? null : k.to };
}

function parseKept(raw: string | null): Kept | null {
  if (raw === null) return null;
  try {
    const k = JSON.parse(raw) as Partial<Kept> | null;
    const v = k?.view;
    if (!k || typeof k.to !== "string" || typeof k.at !== "number" || !v || !isBounds(v.bounds) || typeof v.url !== "string") return null;
    return {
      to: k.to,
      at: k.at,
      asked: k.asked === true,
      session: typeof k.session === "string" && k.session !== "" ? k.session : null,
      view: {
        state: v.state === "hidden" || v.state === "minimized" ? v.state : "shown",
        maximized: v.maximized === true,
        bounds: v.bounds,
        url: v.url,
        windows: Array.isArray(v.windows) ? v.windows.filter((w) => w && typeof w.url === "string" && isBounds(w.bounds)).map((w) => ({ url: w.url, bounds: w.bounds, ...draftsOf(w) })) : [],
        ...draftsOf(v),
      },
    };
  } catch {
    return null;
  }
}

function draftsOf(o: { drafts?: unknown }): { drafts?: Drafts } {
  const drafts = parseDrafts(o.drafts);
  return Object.keys(drafts).length > 0 ? { drafts } : {};
}

function isBounds(b: unknown): b is Bounds {
  const r = b as Partial<Bounds> | null | undefined;
  return !!r && [r.x, r.y, r.width, r.height].every((n) => typeof n === "number" && Number.isFinite(n)) && r.width! > 0 && r.height! > 0;
}

/** Whether enough of `b` is on one of the screens to be grabbed — a monitor may be gone since. */
export function onScreen(b: Bounds, areas: readonly Bounds[]): boolean {
  return areas.some((a) => {
    const w = Math.min(b.x + b.width, a.x + a.width) - Math.max(b.x, a.x);
    const h = Math.min(b.y + b.height, a.y + a.height) - Math.max(b.y, a.y);
    return w >= 100 && h >= 100;
  });
}
