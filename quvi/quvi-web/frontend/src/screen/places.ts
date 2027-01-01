import { appPath, fetchAppPage } from '../apps';
import { MARKET_PATH, MY_APPS_PATH } from '../apps/paths';
import { AUDIT_LOG_PATH } from '../audit/AuditLog';
import { confirmDialog } from '../components/ConfirmDialog';
import { DESKTOP_PATH } from '../desktop/api';
import { lossOnLeaving, lostOnLeaving } from '../desktop/unsent';
import { t } from '../i18n';
import { overview } from '../market/api';
import { findRooms, getRoom } from '../messages/api';
import { MESSAGES_PATH, roomPath } from '../messages/paths';
import { SERVERS_PATH } from '../servers/api';
import { listSessions, listSubSessions } from '../session/api';
import { NEW_CONVERSATION_PATH, sessionPath } from '../session/SessionList';
import { workStateOf } from '../session/WorkLine';
import type { SessionSummary } from '../session/types';
import { currentHome } from '../shell/home';
import { canGoBack, canGoForward, goBack, goForward, navigate, withoutAsking } from '../shell/router';

// The screens of the console somebody else than the person's own hand may take them to: the voice, on their words. Only what they could
// open themselves, on this page alone, and never over something they would lose.

/** Screens that stand in the menu of some people only. */
export interface Offered { settings: boolean; servers: boolean; auditLog: boolean; noMessages?: boolean; noMarket?: boolean }

let offered: Offered = { settings: false, servers: false, auditLog: false };
export function tellOffered(now: Offered): void {
  offered = now;
}

const FIXED = {
  home: () => {
    const home = currentHome();
    return home.kind === 'chat' ? sessionPath(home.id) : NEW_CONVERSATION_PATH;
  },
  new_conversation: () => NEW_CONVERSATION_PATH,
  messages: () => (offered.noMessages ? null : MESSAGES_PATH),
  explore: () => MY_APPS_PATH,
  market: () => (offered.noMarket ? null : MARKET_PATH),
  desktop_app: () => DESKTOP_PATH,
  settings: () => (offered.settings ? '/settings' : null),
  servers: () => (offered.servers ? SERVERS_PATH : null),
  audit_log: () => (offered.auditLog ? AUDIT_LOG_PATH : null),
} satisfies Record<string, () => string | null>;

const NAMED = ['app', 'conversation', 'room'] as const;
type Named = (typeof NAMED)[number];

/** The task of the main conversation that was handed on last. */
const LAST_TASK = 'last_task';

export const PLACES = [...Object.keys(FIXED), ...NAMED, LAST_TASK, 'back', 'forward'];

/** `state` and `minutesAgo`, since it was begun: what tells two conversations of one name apart. */
interface Found { id: string; name: string; state?: string; minutesAgo?: number }

export type Went =
  | { kind: 'moved'; path: string; task?: Found }
  /** They were on that screen already. */
  | { kind: 'there'; path: string; task?: Found }
  /** It was tried, and the same screen still stands. */
  | { kind: 'stayed' }
  /** The person is asked on the screen whether to lose what they wrote, and goes there when they say so. */
  | { kind: 'asks' }
  /** A dialog holds the screen: it is answered first. */
  | { kind: 'held' }
  /** One alone is found when it holds only some of the words. */
  | { kind: 'several'; found: Found[] }
  /** `others`: some of what there is, for a name that was heard wrongly. */
  | { kind: 'none'; others?: Found[] }
  | { kind: 'not-offered' };

const FOUND_MAX = 8;
const OTHERS_MAX = 30;
/** The browser goes back or forward some time after it is asked. */
const STEP_MS = 1_000;
const POLL_MS = 20;

const PATH_OF: Record<Named, (id: string) => string> = { app: appPath, conversation: sessionPath, room: (id) => roomPath(id) };

interface Conversation extends Found { text: string }
const conversation = (one: SessionSummary): Conversation => {
  const { id, title, task, createdAt, updatedAt } = one;
  const state = workStateOf(one);
  const begun = createdAt ?? updatedAt;
  return {
    id, name: title?.trim() || task?.trim() || '', text: `${title ?? ''} ${task ?? ''}`.normalize('NFC').toLowerCase(),
    ...(state ? { state } : {}), ...(begun ? { minutesAgo: Math.max(0, Math.round((Date.now() - begun) / 60_000)) } : {}),
  };
};
const told = ({ text: _, ...one }: Conversation): Found => one;

/** What the agent was given to do, the newest first. A finished task leaves the person's list and its search, and its card still stands. */
async function handedOn(): Promise<Conversation[]> {
  const home = currentHome();
  if (home.kind !== 'chat') return [];
  // They come by when they last moved: one handed on earlier may have moved since.
  const works = await listSubSessions(home.id).catch(() => []);
  return [...works].sort((a, b) => (b.createdAt ?? b.updatedAt) - (a.createdAt ?? a.updatedAt)).map(conversation);
}

/** `near`: they hold only some of the words, so that not even one alone is surely meant. */
interface Finds { found: Found[]; near?: boolean }

async function findConversations(words: string): Promise<Finds> {
  const listed = async (search?: string) => (await listSessions({ ...(search ? { search } : {}), limit: words ? OTHERS_MAX : FOUND_MAX })).items.map(conversation);
  const [works, titled] = await Promise.all([handedOn(), listed(words)]);
  const both = (more: Conversation[]) => [...new Map([...works.slice(0, words ? undefined : FOUND_MAX), ...more].map((one) => [one.id, one])).values()];
  if (!words) return { found: both(titled).map(told) };
  const asked = words.normalize('NFC').toLowerCase();
  const whole = both(titled).filter((one) => one.text.includes(asked) || titled.some(({ id }) => id === one.id));
  if (whole.length > 0) return { found: whole.slice(0, FOUND_MAX).map(told) };
  // Said from memory, a name comes with words that are not in it: those that hold the most of them are meant.
  const said = asked.split(/\s+/);
  const parts = said.filter((part) => part.length > 1);
  const all = both(await listed()).map((one) => ({ one, fits: parts.filter((part) => one.text.includes(part)).length }));
  const most = Math.max(0, ...all.map(({ fits }) => fits));
  if (most * 2 < parts.length || most === 0) return { found: [] };
  const best = all.filter(({ fits }) => fits === most).map(({ one }) => one);
  return { found: best.slice(0, FOUND_MAX).map(told), near: !best.every((one) => said.every((part) => one.text.includes(part))) };
}

async function find(what: Named, words: string): Promise<Finds> {
  if (what === 'app') {
    const { items, incomplete } = await fetchAppPage({ q: words, size: words ? FOUND_MAX : OTHERS_MAX });
    // The one they mean may be among those not read: neither "none" nor the only one that was found is an answer.
    if (incomplete) throw new Error('the apps could not all be read');
    return { found: items.map(({ id, name }) => ({ id, name })) };
  }
  if (what === 'conversation') return findConversations(words);
  return { found: words ? (await findRooms(words)).rooms.filter((room) => room.agentsRead).slice(0, FOUND_MAX).map(({ id, name }) => ({ id, name })) : [] };
}

const plain = (name: string) => name.normalize('NFC').toLowerCase().replace(/\s+/g, '');

/** @param id one that an earlier call found; it stands over `name` */
export async function goTo(place: string, name = '', id = ''): Promise<Went> {
  if (place === 'back') return step(canGoBack, goBack);
  if (place === 'forward') return step(canGoForward, goForward);
  // The bare address shows home itself.
  if (place === 'home' && window.location.pathname === '/') return { kind: 'there', path: '/' };
  if (Object.hasOwn(FIXED, place)) {
    const path = FIXED[place as keyof typeof FIXED]();
    return path === null ? { kind: 'not-offered' } : leaveFor(path);
  }
  if (place === 'room' && offered.noMessages) return { kind: 'not-offered' };
  if (place === LAST_TASK) {
    const [last] = await handedOn();
    if (!last) return { kind: 'none', others: (await findConversations('')).found };
    const went = leaveFor(sessionPath(last.id));
    return went.kind === 'moved' || went.kind === 'there' ? { ...went, task: told(last) } : went;
  }
  if (!(NAMED as readonly string[]).includes(place)) return { kind: 'none' };
  const what = place as Named;
  if (id && what === 'room' && !(await getRoom(id)).agentsRead) return { kind: 'none' };
  if (id) return leaveFor(PATH_OF[what](id));
  const words = name.trim();
  const { found, near }: Finds = words ? await find(what, words) : { found: [] };
  const same = found.filter((one) => plain(one.name) === plain(words));
  const one = same.length === 1 ? same[0] : found.length === 1 && !near ? found[0] : null;
  if (one) return leaveFor(PATH_OF[what](one.id));
  if (found.length > 0) return { kind: 'several', found };
  return { kind: 'none', others: (await find(what, '')).found };
}

export function leaveFor(path: string): Went {
  // Who is there already leaves nothing.
  if (addressNow() === path) return { kind: 'there', path };
  const from = addressNow();
  return leaveBy(() => navigate(path)) ?? (addressNow() === from ? { kind: 'stayed' } : { kind: 'moved', path });
}

/** What the address bar says: whether somebody was moved is read from it, not from what was asked for. */
export const addressNow = () => `${window.location.pathname}${window.location.search}`;

async function step(can: () => boolean, goes: () => boolean): Promise<Went> {
  if (document.querySelector('[aria-modal="true"]')) return { kind: 'held' };
  if (!can()) return { kind: 'stayed' };
  const from = addressNow();
  const kept = leaveBy(goes);
  if (kept) return kept;
  const until = performance.now() + STEP_MS;
  while (addressNow() === from) {
    if (performance.now() >= until) return { kind: 'stayed' };
    await new Promise((resolve) => { setTimeout(resolve, POLL_MS); });
  }
  return { kind: 'moved', path: window.location.pathname };
}

/** Null when it went. */
function leaveBy(go: () => boolean): Went | null {
  let went = true;
  return hold(() => { went = go(); }) ?? (went ? null : { kind: 'asks' });
}

/** Goes at once when nothing is lost by it. */
export function hold(go: () => void): Went | null {
  if (document.querySelector('[aria-modal="true"]')) return { kind: 'held' };
  if (lostOnLeaving()) {
    void confirmDialog(lossOnLeaving(t('screen.leave.body')), {
      title: t('inbox.leave.title'), confirmLabel: t('inbox.leave.discard'), cancelLabel: t('inbox.leave.stay'), danger: true,
    }).then((ok) => { if (ok) withoutAsking(go); });
    return { kind: 'asks' };
  }
  go();
  return null;
}

/** What there is to pick from on a screen that lists things. */
export async function listedOn(place: string): Promise<{ total: number; names: string[] } | null> {
  if (place === 'explore') {
    const { items, total, incomplete } = await fetchAppPage({ size: OTHERS_MAX });
    if (incomplete) return null;
    return { total, names: items.map(({ name }) => name) };
  }
  if (place === 'market') {
    const { items } = await overview();
    return { total: items.length, names: items.slice(0, OTHERS_MAX).map(({ name }) => name) };
  }
  return null;
}
