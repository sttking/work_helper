import { useRef } from 'react';
import { showAlert } from '../components/Toast';
import { describeFailure } from '../session/failure';
import { isClosedToAgents } from './closed';

// Saving a file on the person's words: only what the screen lets them download by hand, by the same call. Whatever draws such a file says so
// itself (`useDownload`), so a file that no screen offers is not reached.

/** `data`: the rows that stand in the data view, as `csv` or `xlsx`. */
export const DOWNLOADED = ['file', 'data'] as const;
export type Downloaded = (typeof DOWNLOADED)[number];

/**
 * `opened`: not by this page: its address was opened in a new tab, which the browser may have held back. `busy`: another one is still on its way,
 * so this one was not asked for. `nothing`: there is none in this format. `refused`: nothing came, and the screen has told why.
 */
export type Saved = 'saved' | 'opened' | 'busy' | 'nothing' | 'refused';

export interface Offer {
  what: Downloaded;
  /** Of `data`: the format. */
  name: string;
  /** It is the one open beside the conversation. */
  open?: boolean;
  /** Ends once the browser has it. Without a word of how it went, it is saved. */
  save: () => Promise<void | Saved>;
}

const offers = new Map<object, { el: Element; now: { current: Offer[] } }>();

/** The element stands for these while it is drawn. */
export function useDownload(...offered: Offer[]): (el: Element | null) => void {
  const now = useRef(offered);
  now.current = offered;
  return useRef((el: Element | null) => {
    if (el) offers.set(now, { el, now });
    else offers.delete(now);
  }).current;
}

/** Saved by their press: a failure is told on the screen. */
export function saveByHand(save: Offer['save']): void {
  save().catch((e: unknown) => showAlert(describeFailure(e), 'error'));
}

/** As it is said: without marks and spaces. */
const heard = (text: string) => text.normalize('NFC').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '');
const stem = (name: string) => heard((name.split('/').pop() ?? name).replace(/\.[^.]+$/, ''));
const drawnNow = (el: Element) => typeof el.checkVisibility !== 'function' || el.checkVisibility({ visibilityProperty: true });
const inSight = (el: Element) => {
  const { top, bottom, height } = el.getBoundingClientRect();
  return height > 0 && bottom > 0 && top < window.innerHeight;
};

interface Standing extends Offer { el: Element }

/** One of each name, the last or the open one, in the order they stand. */
function standing(what: Downloaded): Standing[] {
  const all = [...offers.values()].filter(({ el }) => el.isConnected && drawnNow(el) && !isClosedToAgents(el))
    .sort((a, b) => (a.el.compareDocumentPosition(b.el) & Node.DOCUMENT_POSITION_FOLLOWING ? -1 : 1))
    .flatMap(({ el, now }) => now.current.filter((one) => one.what === what).map((one) => ({ ...one, el })));
  const byName = new Map<string, Standing>();
  for (const one of all) if (one.open || !byName.get(one.name)?.open) byName.set(one.name, one);
  return [...byName.values()];
}

function meant(all: Standing[], words: string): Standing[] {
  const said = heard(words);
  if (said) {
    const same = all.filter((one) => heard(one.name) === said || stem(one.name) === said);
    return same.length ? same : all.filter((one) => heard(one.name).includes(said));
  }
  const open = all.filter((one) => one.open);
  if (open.length === 1) return open;
  const seen = all.filter(({ el }) => inSight(el));
  return seen.length ? seen : all;
}

function cameTo(came: void | Saved, name: string): DownloadDid {
  switch (came) {
    case 'opened': case 'busy': return { kind: came };
    case 'nothing': return { kind: 'none', names: [] };
    case 'refused': return { kind: 'failed' };
    default: return { kind: 'ok', name };
  }
}

export type DownloadDid =
  /** `coming`: asked for and still on its way. The browser saves it once it is there, and the screen says so if it fails. */
  | { kind: 'ok'; name: string; coming?: true }
  | { kind: 'several' | 'none'; names: string[] }
  /** The screen asks them something first. */
  | { kind: 'asks' }
  | { kind: 'opened' | 'busy' }
  | { kind: 'failed'; why?: string };

const WAITS_MS = 8_000;
const LOOKS_MS = 100;
const NAMES = 12;

/** @param words some of its name, when several are there; else the one that is open, or the only one in sight */
export async function download(what: Downloaded, words = ''): Promise<DownloadDid> {
  const all = standing(what);
  const found = meant(all, what === 'data' ? words || 'xlsx' : words);
  if (found.length !== 1) return { kind: found.length ? 'several' : 'none', names: (found.length ? found : all).slice(-NAMES).map((one) => one.name) };
  const { name, save } = found[0];
  let did: DownloadDid | undefined;
  const saving = save().then((came) => cameTo(came, name), (e: unknown): DownloadDid => {
    const why = describeFailure(e);
    showAlert(why, 'error');
    return { kind: 'failed', why };
  }).then((done) => { did = done; });
  for (const until = performance.now() + WAITS_MS; !did && performance.now() < until;) {
    if (document.querySelector('[aria-modal="true"]')) return { kind: 'asks' };
    await Promise.race([saving, new Promise((resolve) => { setTimeout(resolve, LOOKS_MS); })]);
  }
  return did ?? { kind: 'ok', name, coming: true };
}
