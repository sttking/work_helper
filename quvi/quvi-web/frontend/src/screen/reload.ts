import { useEffect, useRef } from 'react';
import { confirmDialog } from '../components/ConfirmDialog';
import { lostOnReload, namedLosses } from '../desktop/unsent';
import { t } from '../i18n';
import { fetchAnew } from './anew';
import { writeOver } from './overReload';
import { showAlert } from '../components/Toast';

// The page, or one part of it, loaded anew on the person's words. What they made and would lose is asked about first, by the screen; the
// rest goes over with the tab (overReload.ts).

/** `everything`: the page, with every file of it fetched from the server again (anew.ts). */
export const RELOADS = ['page', 'everything', 'app', 'canvas'] as const;
export type Reloads = (typeof RELOADS)[number];

/** `lost`: something the person made there goes with it. `load`: resolves once it stands again, false when it did not come. */
interface Part { lost: () => boolean; load: () => Promise<boolean> }
const parts = new Map<Reloads, Part>();

/** For as long as `part` is not null. */
export function useReloadable(name: 'app' | 'canvas', part: Part | null): void {
  const now = useRef(part);
  now.current = part;
  const here = part !== null;
  useEffect(() => {
    if (!here) return undefined;
    const one: Part = { lost: () => now.current?.lost() === true, load: async () => await now.current?.load() ?? false };
    parts.set(name, one);
    return () => { if (parts.get(name) === one) parts.delete(name); };
  }, [name, here]);
}

/** Has to be done before the page goes, such as a request under way. The page goes without it when it takes too long. */
const settling = new Set<() => Promise<unknown>>();
export function beforeReload(settle: () => Promise<unknown>): () => void {
  settling.add(settle);
  return () => { settling.delete(settle); };
}
const SETTLES_MS = 2_000;

/** `go`: nothing is loaded anew before it is called, so that whoever asked can be answered first; the person is still asked when
 * something would be lost by then. */
export type Reloaded = { kind: 'ready'; go: () => void }
  /** The part stands again. */
  | { kind: 'ok' }
  /** The person is asked on the screen whether to lose something, and it goes when they say so. */
  | { kind: 'asks' }
  | { kind: 'held' | 'not-here' | 'stayed' | 'no-server' };

export async function reload(what: Reloads): Promise<Reloaded> {
  const part = parts.get(what);
  if ((what === 'app' || what === 'canvas') && !part) return { kind: 'not-here' };
  if (document.querySelector('[aria-modal="true"]')) return { kind: 'held' };
  // What the browser would not keep over the reload is lost with it.
  const loses = () => (part ? part.lost() : lostOnReload() || !writeOver(false));
  const ask = (next: () => Promise<unknown>) => {
    const said = t(`screen.reload.${what === 'everything' ? 'page' : what}`);
    void confirmDialog((part ? [said] : [...namedLosses(), said]).join('\n'), {
      title: t('inbox.leave.title'), confirmLabel: t('screen.reload.discard'), cancelLabel: t('inbox.leave.stay'), danger: true,
    }).then((ok) => { if (ok) void next(); });
  };
  const leave = () => settled().then(loadPage);
  const leaveAnew = async () => { if (await fetchAnew()) await leave(); else showAlert(t('screen.anew.none'), 'error'); };
  if (loses()) {
    ask(part ? part.load : what === 'everything' ? leaveAnew : leave);
    return { kind: 'asks' };
  }
  if (what === 'everything' && !await fetchAnew()) return { kind: 'no-server' };
  // Between the answer and the page going the person may have made something more.
  if (!part) return { kind: 'ready', go: () => { void settled().then(() => (loses() ? ask(leave) : loadPage())); } };
  return { kind: await part.load() ? 'ok' : 'stayed' };
}

async function settled(): Promise<void> {
  await Promise.race([
    Promise.allSettled([...settling].map((settle) => settle())),
    new Promise((resolve) => { setTimeout(resolve, SETTLES_MS); }),
  ]);
}

function loadPage(): void {
  writeOver(true);
  // Nothing is lost, or the person has said so: the browser does not ask again.
  window.addEventListener('beforeunload', (e) => e.stopImmediatePropagation(), { capture: true, once: true });
  window.location.reload();
}

/** Waits until `is` holds, but not for long. */
export async function comes(is: () => boolean): Promise<boolean> {
  const until = performance.now() + COMES_MS;
  while (!is() && performance.now() < until) await new Promise((resolve) => { setTimeout(resolve, POLL_MS); });
  return is();
}
const COMES_MS = 8_000;
const POLL_MS = 50;
