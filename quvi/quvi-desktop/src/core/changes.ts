// What changed in the app for the person, in their words: the notice after an update and the desktop app screen show it. The pull
// request that changes something a person notices adds its sentence (src/i18n) at the end. No version stands here: releases are cut without
// anybody writing one, so an app tells the sentences the version before it did not have. Without a new one it tells its number alone.
import { inLanguage, type Key, language, LANGUAGES, say } from "./i18n";
import { isNewer } from "./version";

/** Oldest first, one short sentence each. */
const CHANGES: readonly Key[] = [
  "news.byItself",
  "news.told",
  "news.minutes",
  "news.find",
  "news.updateButton",
  "news.trayDesign",
  "news.voiceWork",
  "news.darkFixes",
  "news.voiceHold",
  "news.voiceKeyMac",
  "news.staySignedIn",
  "news.language",
  "news.dockMac",
  "news.signInHere",
  "news.openInApp",
  "news.camera",
  "news.shell",
  "news.hands",
  "news.pcAccess",
];

/** A sentence is known by its Korean words: installed apps have them written down as what they told, and an index lists them. ⚠ They do not change. */
const NAMED_IN = "ko";
const inWords = (lang: string): readonly string[] => inLanguage(lang, () => CHANGES.map((k) => say(k)));
const NAMES = inWords(NAMED_IN);

/** Sentences as they are written down, in the person's language where this app has it. */
export const toldNow = (names: readonly string[]): readonly string[] => names.map((n) => (NAMES.includes(n) ? say(CHANGES[NAMES.indexOf(n)]!) : n));

/** What the first apps that kept a record had, though they did not write it down. */
const FIRST = NAMES.slice(0, 2);
/** More than a notice holds is not read. */
const TELL_AT_MOST = 5;

/** How many sentences the release's index carries: an app further behind than this is told the newest. */
const PUBLISH_AT_MOST = 20;

/**
 * The sentences for the release's index (`releaseNotes` of latest.yml and latest-mac.yml), so that an app can say what a version
 * brings before it goes in. One line on purpose: a macOS app from before this refuses an index with a block of text in it
 * (core/macUpdate.ts), and would never update again.
 */
export function publishedChanges(all: readonly string[] = NAMES, others: Readonly<Record<string, readonly string[]>> = otherWords()): string {
  const newest = (l: readonly string[]) => l.slice(-PUBLISH_AT_MOST);
  // The other languages come after the names, in one object: an app from before them reads only the strings.
  return JSON.stringify([...newest(all), Object.fromEntries(Object.entries(others).map(([lang, l]) => [lang, newest(l)]))]);
}
const otherWords = () => Object.fromEntries(LANGUAGES.filter((l) => l !== NAMED_IN).map((l) => [l, inWords(l)]));

/** What a version whose index says `published` has and this one has not, newest first. Empty for an index that does not say. */
export function changesIn(published: unknown, all: readonly string[] = NAMES): readonly string[] {
  if (typeof published !== "string") return [];
  try {
    const read: unknown = JSON.parse(published);
    const names = strings(read) ?? [];
    const others = (Array.isArray(read) && read.find((x) => typeof x === "object" && x !== null)) as Record<string, unknown> | false | undefined;
    const said = language() === NAMED_IN || !others ? null : (strings(others[language()]) ?? strings(others["en"]));
    // Words that do not stand one for one beside the names are nobody's.
    const words = said?.length === names.length ? said : names;
    return words.filter((_, i) => !all.includes(names[i]!)).reverse();
  } catch {
    return [];
  }
}

/** What the app keeps of the version it runs. `updatedAt`: null for a first install. */
export interface Ran {
  version: string;
  updatedAt: number | null;
  /** What it told as changed, newest first. */
  changes: readonly string[];
  /** Every sentence it had: the next version tells the others. */
  had: readonly string[];
}

const strings = (v: unknown): string[] | null => (Array.isArray(v) ? v.filter((x): x is string => typeof x === "string") : null);

export function parseRan(raw: string | null): Ran | null {
  if (raw === null) return null;
  try {
    const r = JSON.parse(raw) as Partial<Ran> | null;
    if (typeof r?.version !== "string") return null;
    return {
      version: r.version,
      updatedAt: typeof r.updatedAt === "number" ? r.updatedAt : null,
      changes: strings(r.changes) ?? [],
      had: strings(r.had) ?? FIRST,
    };
  } catch {
    return null;
  }
}

/**
 * What this start is to the version it runs. `first`: the first start after an update. `installed`: the version an app from before
 * this record was putting in - without it, that update could not be told from a first install.
 */
export function ranNow(
  before: Ran | null, installed: string | null, running: string, now: number, all: readonly string[] = NAMES,
): { ran: Ran; first: boolean } {
  if (before?.version === running) return { ran: before, first: false };
  const first = before === null ? installed === running : isNewer(running, before.version);
  const changes = first ? all.filter((c) => !before?.had.includes(c)).slice(-TELL_AT_MOST).reverse() : [];
  return { ran: { version: running, updatedAt: first ? now : null, changes, had: all }, first };
}
