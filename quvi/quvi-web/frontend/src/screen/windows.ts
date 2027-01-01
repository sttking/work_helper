import { authFetch } from '../auth/token';

// The windows on which the desktop app itself asks the person: a command to run, a sign-in step, a folder of the PC. This page draws none of
// them; the app tells what stands on them, without what is typed there, and draws the mark or writes the words. Nothing here presses.
// A browser's tab sees no other program, so there the server passes the same on to the person's app, which then leaves out the names of the PC.

/** `quvi-desktop` `NativeAskWindow`. */
export interface AppWindow {
  id: number;
  about: string;
  conversation?: string;
  /** The person sees it now; the others wait behind it. */
  shown: boolean;
  lines: string[];
  buttons: { name: string; answers?: 'approve' | 'reject'; disabled?: true }[];
  choices?: { name: string; on: boolean }[];
  fields?: { name: string; writable: boolean }[];
  /** Shown there too, and told only when that window is read by its `id`. */
  onAsking?: string[];
  withheld?: string[];
}

type Marked = 'marked' | 'disabled' | 'behind' | 'none' | 'gone';
type Written = 'written' | 'too-long' | 'behind' | 'none' | 'gone';

interface Asks {
  now?(): Promise<{ open: { about: string }[] } | null>;
  read?(id?: number): Promise<AppWindow[]>;
  mark?(id: number, button: string): Promise<Marked>;
  write?(id: number, text: string): Promise<Written>;
}

/** The app gives a page of its own less than this to answer. */
const APP_MS = 1_500;
/** An app over the server has as long. Every mark on this page waits for it too, so one that is not there or was late is left alone for a while. */
const BESIDE_MS = 1_500;
const LEFT_ALONE_MS = 15_000;
let leftAloneUntil = 0;
/** It was late or the server did not answer: until it is asked again, whether it asks anything is not known. */
let unheard = false;
const REF = /^window:(\d+):(.*)$/s;

const asks = () => (window as { quringNative?: { asks?: Asks } }).quringNative?.asks ?? beside;

interface Passed { linked: boolean; reads: boolean; windows?: AppWindow[]; did?: string }
async function pass(ask: { what: 'read'; window?: number; agent?: true } | { what: 'mark'; window: number; button: string } | { what: 'write'; window: number; text: string }): Promise<Passed> {
  const res = await authFetch('/api/desktop-asks', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(ask) });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return await res.json() as Passed;
}
/** The person's app is linked and does not tell of its windows, being from before it could, or did not answer. */
let silent = false;
const leaveAlone = (late: boolean) => {
  unheard = late;
  leftAloneUntil = performance.now() + LEFT_ALONE_MS;
};
const isLeftAlone = () => performance.now() < leftAloneUntil;
const beside = {
  read: async (id?: number, agent?: true) => {
    if (isLeftAlone()) return [];
    const { linked, windows } = await pass({ what: 'read', window: id, agent });
    if (!linked) leaveAlone(false);
    silent = linked && !windows;
    return (windows ?? []).filter((one) => id === undefined || one.id === id);
  },
  mark: async (id: number, button: string) => ((await pass({ what: 'mark', window: id, button })).did ?? 'gone') as Marked,
  write: async (id: number, text: string) => ((await pass({ what: 'write', window: id, text })).did ?? 'gone') as Written,
} satisfies Asks;

async function inTime<T>(answer: Promise<T>): Promise<T | null> {
  let timer: ReturnType<typeof setTimeout>;
  const late = new Promise<null>((resolve) => { timer = setTimeout(() => resolve(null), asks() === beside ? BESIDE_MS : APP_MS); });
  try {
    return await Promise.race([answer.catch(() => null), late]);
  } finally {
    clearTimeout(timer!);
  }
}

/** The one they see first. `unread`: what those are about that the app cannot tell of, being from before it could. `where`: the app is this
 *  page's own, or runs beside it, and may be `silent` or late there: whether it asks anything is then not known. */
export async function windowsNow(): Promise<{ windows: AppWindow[]; unread: string[]; where: 'here' | 'beside' | 'silent' }> {
  const app: Asks = asks();
  if (app.read) {
    const windows = await inTime(app.read());
    if (app === beside) {
      if (windows === null) leaveAlone(true);
      const isUnknown = !windows?.length && (isLeftAlone() ? unheard : silent);
      return { windows: windows ?? [], unread: [], where: isUnknown ? 'silent' : 'beside' };
    }
    if (windows) return { windows, unread: [], where: 'here' };
  }
  const open = app.now ? await inTime(app.now()) : null;
  return { windows: [], unread: open?.open.map((one) => one.about) ?? [], where: 'here' };
}

/** One with the names of the PC on it as well: only when the person asks about that window. */
export async function windowAsked(one: AppWindow): Promise<AppWindow> {
  if (!one.onAsking) return one;
  return (await inTime(asks().read?.(one.id) ?? Promise.resolve([])))?.[0] ?? one;
}

type ReadForAgent = Omit<AppWindow, 'id' | 'onAsking'>;

/**
 * For the agent that looks. Whether it gets the names of the PC is the deployment's to say, and comes with what the server asks. Without them
 * it is the reading the app makes for that, which holds nothing to guess one by; an app that knows no such reading is not asked for the other.
 * A browser's tab has them over the server, which holds the app to the same.
 */
export async function windowsForAgent(withNames: boolean): Promise<{ desktopWindows?: ReadForAgent[]; desktopWindowsUnread?: string[]; withoutPcNames?: true }> {
  const app = (window as { quringNative?: { asks?: Asks & { readForAgent?(): Promise<ReadForAgent[]> } } }).quringNative?.asks;
  if (!app) return windowsBesideForAgent(withNames);
  const without = withNames ? {} : { withoutPcNames: true as const };
  const read = withNames
    ? app.read && await inTime(app.read().then((all) => Promise.all(all.map(async (one) => (one.onAsking && (await app.read!(one.id))[0]) || one))))
    : app.readForAgent && await inTime(app.readForAgent());
  if (read) return { ...without, ...(read.length ? { desktopWindows: read.map((one) => ({ ...one, id: undefined, onAsking: undefined })) } : {}) };
  const unread = (app.now ? await inTime(app.now()) : null)?.open.map((one) => one.about) ?? [];
  return { ...without, ...(unread.length ? { desktopWindowsUnread: unread } : {}) };
}

async function windowsBesideForAgent(withNames: boolean): Promise<{ desktopWindowsBeside?: true; desktopWindows?: ReadForAgent[]; withoutPcNames?: true }> {
  const read = await inTime(beside.read(undefined, true));
  // Not linked, late, or from before it could: the server says what it knows of the app itself.
  if (!read || silent || isLeftAlone()) return {};
  const whole = withNames ? await Promise.all(read.map(async (one) => (one.onAsking && (await inTime(beside.read(one.id, true)))?.[0]) || one)) : read;
  return { desktopWindowsBeside: true, desktopWindows: whole.map((one) => ({ ...one, id: undefined, onAsking: undefined })), ...(withNames ? {} : { withoutPcNames: true as const }) };
}

/** What stands on one, to find it by words. */
export const wordsOf = (one: AppWindow) => [one.about, one.conversation ?? '', ...one.lines].join(' ');

export interface WindowButton { ref: string; name: string; about: string; answers?: 'approve' | 'reject'; disabled?: true; inDesktopWindow: true; behind?: true; words: string }

export const buttonsOf = (windows: AppWindow[]): WindowButton[] => windows.flatMap((one) => [...one.buttons, ...(one.choices ?? []).filter(({ name }) => name !== '').map(({ name }) => ({ name }))].map((button) => ({
  ref: `window:${one.id}:${button.name}`, ...button, about: one.about, inDesktopWindow: true as const, words: wordsOf(one), ...(one.shown ? {} : { behind: true as const }),
})));

export const isWindowRef = (ref: string) => REF.test(ref);

let markedIn: number | null = null;

export async function markIn(ref: string): Promise<Marked> {
  const [, id, button] = REF.exec(ref) ?? [];
  const app: Asks = asks();
  if (!app.mark || button === undefined) return 'gone';
  markedIn = Number(id);
  return await inTime(app.mark(markedIn, button)) || 'gone';
}

/** Takes the mark away; no button has no name. */
export function unmarkWindow(): void {
  if (markedIn !== null) asks().mark?.(markedIn, '').catch(() => undefined);
  markedIn = null;
}

/** The window's field for the person's own words, by its name; none has the caret or stands before the page's own fields. */
export async function windowField(called: (name: string) => boolean): Promise<{ name: string; write(text: string): Promise<Written> } | null> {
  const app: Asks = asks();
  if (!app.write) return null;
  const { windows } = await windowsNow();
  for (const one of windows) {
    const field = one.fields?.find((f) => f.writable && called(f.name));
    if (field) return { name: field.name, write: async (text) => await inTime(app.write!(one.id, text)) ?? 'gone' };
  }
  return null;
}
